package com.listen.samebeat.data.download

import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.util.Log
import androidx.core.content.ContextCompat
import com.listen.samebeat.data.local.DownloadedTrackDao
import com.listen.samebeat.data.local.DownloadedTrackEntity
import com.listen.samebeat.data.local.PreferencesRepository
import com.listen.samebeat.data.local.toTrack
import com.listen.samebeat.data.model.DownloadStorageType
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.data.stream.StreamExtractor
import com.listen.samebeat.playback.GoogleVideoChunkHelper
import com.listen.samebeat.playback.MediaCacheManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

object DownloadStatus {
    const val DOWNLOADING = "DOWNLOADING"
    const val COMPLETED = "COMPLETED"
    const val FAILED = "FAILED"
}

data class StorageVolumeInfo(
    val type: DownloadStorageType,
    val label: String,
    val rootPath: String?,
    val available: Boolean,
    val freeBytes: Long
)

data class StorageSummary(
    val internal: StorageVolumeInfo,
    val sdCard: StorageVolumeInfo,
    val totalUsedBytes: Long
)

sealed class StorageResolutionResult {
    data class Ready(val volume: StorageVolumeInfo) : StorageResolutionResult()
    data object SdCardUnavailablePromptNeeded : StorageResolutionResult()
}

sealed class OfflinePlaybackDecision {
    data class PlayLocalFile(
        val localPath: String,
        val mimeType: String,
        val storageType: DownloadStorageType
    ) : OfflinePlaybackDecision()

    data class FallbackOnline(
        val reason: String? = null,
        val sdCardUnavailable: Boolean = false
    ) : OfflinePlaybackDecision()
}

/**
 * Pure storage formatting, download skip/fallback policy, and offline-first playback decision logic
 * (unit-tested independently of Android framework).
 */
object DownloadStorageHelper {

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= 1_073_741_824L -> String.format(Locale.US, "%.1f GB", safe / 1_073_741_824.0)
            safe >= 1_048_576L -> String.format(Locale.US, "%.1f MB", safe / 1_048_576.0)
            safe >= 1_024L -> String.format(Locale.US, "%.0f KB", safe / 1_024.0)
            else -> "$safe B"
        }
    }

    fun formatVolumeLabel(info: StorageVolumeInfo): String {
        return when {
            !info.available -> if (info.type == DownloadStorageType.SD_CARD) {
                "SD Card not detected"
            } else {
                "${info.label} unavailable"
            }
            else -> "${info.label} • ${formatBytes(info.freeBytes)} free"
        }
    }

    fun extensionForMime(mimeType: String?): String {
        val lower = mimeType?.lowercase(Locale.ROOT).orEmpty()
        return when {
            lower.contains("webm") || lower.contains("opus") -> "webm"
            lower.contains("mpeg") || lower.contains("mp3") -> "mp3"
            lower.contains("ogg") -> "ogg"
            else -> "m4a"
        }
    }

    /**
     * Returns true when an existing download record is already COMPLETED with a readable local file
     * and therefore MUST be skipped (never overwritten or re-downloaded) during Download / Download All.
     */
    fun shouldSkipCompletedDownload(
        existing: DownloadedTrackEntity?,
        fileExistsAndReadable: Boolean
    ): Boolean {
        return existing != null &&
            existing.status == DownloadStatus.COMPLETED &&
            existing.localPath.isNotBlank() &&
            fileExistsAndReadable
    }

    /**
     * Deduplicates [tracks] by ID and excludes any track that already has a COMPLETED readable file.
     */
    fun filterTracksNeedingDownload(
        tracks: List<Track>,
        existingById: Map<String, DownloadedTrackEntity>,
        isFileReadable: (String) -> Boolean
    ): List<Track> {
        return tracks
            .filter { it.id.isNotBlank() }
            .distinctBy { it.id }
            .filterNot { track ->
                val existing = existingById[track.id]
                shouldSkipCompletedDownload(
                    existing = existing,
                    fileExistsAndReadable = existing?.localPath?.let(isFileReadable) == true
                )
            }
    }

    /**
     * Resolves the target storage volume before starting a download.
     * Never silently falls back to Internal when SD Card is preferred but unavailable unless
     * [allowInternalFallback] is explicitly confirmed by the user.
     */
    fun resolveDownloadVolume(
        preferred: DownloadStorageType,
        summary: StorageSummary,
        allowInternalFallback: Boolean = false
    ): StorageResolutionResult {
        if (preferred == DownloadStorageType.SD_CARD) {
            if (summary.sdCard.available && !summary.sdCard.rootPath.isNullOrBlank()) {
                return StorageResolutionResult.Ready(summary.sdCard)
            }
            return if (allowInternalFallback) {
                StorageResolutionResult.Ready(summary.internal)
            } else {
                StorageResolutionResult.SdCardUnavailablePromptNeeded
            }
        }
        return StorageResolutionResult.Ready(summary.internal)
    }

    fun decidePlaybackSource(
        record: DownloadedTrackEntity?,
        fileExistsAndReadable: Boolean
    ): OfflinePlaybackDecision {
        if (record == null || record.status != DownloadStatus.COMPLETED || record.localPath.isBlank()) {
            return OfflinePlaybackDecision.FallbackOnline()
        }
        val storageType = runCatching { DownloadStorageType.valueOf(record.storageType) }
            .getOrDefault(DownloadStorageType.INTERNAL)
        if (fileExistsAndReadable) {
            return OfflinePlaybackDecision.PlayLocalFile(
                localPath = record.localPath,
                mimeType = record.mimeType.ifBlank { "audio/mp4" },
                storageType = storageType
            )
        }
        return if (storageType == DownloadStorageType.SD_CARD) {
            OfflinePlaybackDecision.FallbackOnline(
                reason = "SD card unavailable — streaming online",
                sdCardUnavailable = true
            )
        } else {
            OfflinePlaybackDecision.FallbackOnline(
                reason = "Offline file missing — streaming online",
                sdCardUnavailable = false
            )
        }
    }

    fun isSdCardTrackUnavailable(record: DownloadedTrackEntity, fileReadable: Boolean): Boolean {
        return record.status == DownloadStatus.COMPLETED &&
            record.storageType == DownloadStorageType.SD_CARD.name &&
            !fileReadable
    }

    /**
     * Pure Wi-Fi gating rule: when [wifiOnly] is ON, downloads are only permitted on
     * unmetered / Wi-Fi networks.
     */
    fun canDownloadOnNetwork(wifiOnly: Boolean, isOnWifiOrUnmetered: Boolean): Boolean {
        return !wifiOnly || isOnWifiOrUnmetered
    }

    /**
     * Selects tracks eligible for automatic background caching from [recentlyPlayed] and/or
     * [likedSongs], excluding tracks that already have a valid COMPLETED offline file.
     */
    fun selectAutoDownloadCandidates(
        recentlyPlayed: List<Track>,
        likedSongs: List<Track>,
        existingById: Map<String, DownloadedTrackEntity>,
        isFileReadable: (String) -> Boolean,
        autoDownloadRecentEnabled: Boolean,
        recentCap: Int,
        smartDownloadsEnabled: Boolean,
        maxPerSweep: Int = 6
    ): List<Track> {
        val ordered = mutableListOf<Track>()
        if (autoDownloadRecentEnabled) {
            ordered.addAll(recentlyPlayed.take(recentCap.coerceAtLeast(0)))
        }
        if (smartDownloadsEnabled) {
            // Smart downloads prioritizes top Recently Played + Liked tracks
            ordered.addAll(recentlyPlayed.take(25))
            ordered.addAll(likedSongs.take(25))
        }
        return filterTracksNeedingDownload(
            tracks = ordered,
            existingById = existingById,
            isFileReadable = isFileReadable
        ).take(maxPerSweep.coerceAtLeast(0))
    }

    /**
     * Selects the oldest auto-downloaded tracks to prune when auto-downloads exceed
     * [maxAutoCount] or [maxAutoBytes]. NEVER selects manual user downloads (`isAutoDownload == false`).
     */
    fun selectAutoDownloadsToPrune(
        allDownloads: List<DownloadedTrackEntity>,
        maxAutoCount: Int,
        maxAutoBytes: Long
    ): List<DownloadedTrackEntity> {
        val autoCompleted = allDownloads
            .filter { it.isAutoDownload && it.status == DownloadStatus.COMPLETED }
            .sortedBy { it.downloadedAt } // oldest first

        if (autoCompleted.isEmpty()) return emptyList()

        val safeMaxCount = maxAutoCount.coerceAtLeast(0)
        val safeMaxBytes = maxAutoBytes.coerceAtLeast(0L)
        var remainingCount = autoCompleted.size
        var remainingBytes = autoCompleted.sumOf { it.sizeBytes.coerceAtLeast(0L) }

        val toPrune = mutableListOf<DownloadedTrackEntity>()
        for (item in autoCompleted) {
            val overCount = remainingCount > safeMaxCount
            val overBytes = safeMaxBytes > 0L && remainingBytes > safeMaxBytes
            if (!overCount && !overBytes) break
            toPrune.add(item)
            remainingCount -= 1
            remainingBytes = (remainingBytes - item.sizeBytes.coerceAtLeast(0L)).coerceAtLeast(0L)
        }
        return toPrune
    }
}

/**
 * Pure, unit-testable helper for fast bounded `&range=start-end` offline downloading,
 * 64 KB buffered I/O sizing, HTTP 403/416 single-request fallback policy, container MIME sniffing,
 * and contiguous `SimpleCache` span verification.
 */
object OfflineDownloadChunkHelper {
    const val DEFAULT_CHUNK_SIZE_BYTES: Long = 1024L * 1024L // 1 MB per bounded chunk (within GoogleVideoChunkHelper ceiling)
    const val DEFAULT_PARALLEL_WORKERS: Int = 3               // 3 concurrent range workers for fast Wi-Fi fetch on 3 GB RAM
    const val IO_BUFFER_SIZE_BYTES: Int = 64 * 1024           // 64 KB BufferedOutputStream & read buffer (fast on SD card)

    data class ByteRangeChunk(
        val index: Int,
        val startByte: Long,
        val endByte: Long
    ) {
        val expectedLength: Long get() = (endByte - startByte) + 1L
    }

    enum class DownloadFallbackAction {
        SINGLE_REQUEST_FALLBACK,
        FAIL
    }

    data class CacheSpanSlice(
        val position: Long,
        val length: Long,
        val tag: String
    )

    data class PlannedSpanRead(
        val tag: String,
        val skipBytes: Long,
        val copyBytes: Long
    )

    fun resolveTotalContentLength(url: String, probedContentLength: Long = -1L): Long {
        if (probedContentLength > 0L) return probedContentLength
        return GoogleVideoChunkHelper.extractContentLengthFromUrl(url)
    }

    fun parseContentRangeTotal(contentRangeHeader: String?): Long {
        if (contentRangeHeader.isNullOrBlank()) return -1L
        val slash = contentRangeHeader.lastIndexOf('/')
        if (slash < 0 || slash >= contentRangeHeader.lastIndex) return -1L
        val totalPart = contentRangeHeader.substring(slash + 1).trim()
        if (totalPart == "*" || totalPart.isEmpty()) return -1L
        return totalPart.toLongOrNull()?.takeIf { it > 0L } ?: -1L
    }

    /**
     * Uses bounded parallel `&range=start-end` chunks for non-`VISIONOS` `googlevideo.com` URLs
     * when total content length is known (> 0). `c=VISIONOS` stays on a single full-track request
     * (`&range=0-<clen-1>`) to avoid the known second-chunk HTTP 403 cutoff.
     */
    fun shouldUseRangedChunks(url: String, totalBytes: Long): Boolean {
        if (totalBytes <= 0L) return false
        if (!GoogleVideoChunkHelper.isGoogleVideoPlaybackUrl(url)) return false
        val cParam = GoogleVideoChunkHelper.extractQueryParam(url, "c")
        if (GoogleVideoChunkHelper.isVisionOsClientParam(cParam)) return false
        return true
    }

    /**
     * Partitions `[0, totalBytes - 1]` into contiguous inclusive [ByteRangeChunk] slices
     * capped at [chunkSizeBytes] (clamped to `GoogleVideoChunkHelper.MAX_CHUNK_SIZE_BYTES`).
     */
    fun partitionRanges(
        totalBytes: Long,
        chunkSizeBytes: Long = DEFAULT_CHUNK_SIZE_BYTES
    ): List<ByteRangeChunk> {
        if (totalBytes <= 0L || chunkSizeBytes <= 0L) return emptyList()
        val effectiveChunkSize = chunkSizeBytes.coerceIn(1L, GoogleVideoChunkHelper.MAX_CHUNK_SIZE_BYTES)
        val chunks = ArrayList<ByteRangeChunk>(((totalBytes + effectiveChunkSize - 1L) / effectiveChunkSize).toInt())
        var start = 0L
        var index = 0
        while (start < totalBytes) {
            val end = GoogleVideoChunkHelper.computeBoundedChunkEnd(
                startByte = start,
                desiredChunkSize = effectiveChunkSize,
                remainingRequested = -1L,
                totalContentLength = totalBytes
            )
            if (end < start) break
            chunks.add(ByteRangeChunk(index = index, startByte = start, endByte = end))
            start = end + 1L
            index += 1
        }
        return chunks
    }

    /**
     * Decides whether a failed ranged chunk HTTP response should fall back to a single full-track
     * request (e.g. HTTP 403 on `VISIONOS` / strict CDN nodes or HTTP 416 range mismatch) or fail.
     */
    fun decideFallbackOnChunkHttpError(
        httpCode: Int,
        isVisionOs: Boolean = false,
        chunkIndex: Int = 0
    ): DownloadFallbackAction {
        return when {
            httpCode == 403 -> DownloadFallbackAction.SINGLE_REQUEST_FALLBACK
            httpCode == 416 -> DownloadFallbackAction.SINGLE_REQUEST_FALLBACK
            isVisionOs && chunkIndex > 0 -> DownloadFallbackAction.SINGLE_REQUEST_FALLBACK
            else -> DownloadFallbackAction.FAIL
        }
    }

    fun computeProgressPct(completedBytes: Long, totalBytes: Long): Int {
        if (totalBytes <= 0L || completedBytes <= 0L) return 0
        return ((completedBytes * 100L) / totalBytes).toInt().coerceIn(0, 99)
    }

    fun isCompleteCacheEntry(cachedBytes: Long, totalContentLength: Long): Boolean {
        return totalContentLength > 0L && cachedBytes >= totalContentLength
    }

    /**
     * Verifies contiguous coverage of `[0, totalLength)` across cached spans (handling overlapping
     * spans cleanly) and returns the ordered read plan, or `null` if any gap exists.
     */
    fun selectContiguousCacheSpans(
        spans: List<CacheSpanSlice>,
        totalLength: Long
    ): List<PlannedSpanRead>? {
        if (totalLength <= 0L || spans.isEmpty()) return null
        val sorted = spans
            .filter { it.length > 0L && it.position >= 0L }
            .sortedWith(compareBy<CacheSpanSlice> { it.position }.thenByDescending { it.length })
        val plan = ArrayList<PlannedSpanRead>(sorted.size)
        var cursor = 0L
        for (span in sorted) {
            if (cursor >= totalLength) break
            if (span.position > cursor) {
                // Gap detected — cannot reconstruct complete file without network
                return null
            }
            val spanEnd = span.position + span.length
            if (spanEnd <= cursor) continue
            val skip = cursor - span.position
            val copy = minOf(spanEnd, totalLength) - cursor
            if (copy > 0L) {
                plan.add(PlannedSpanRead(tag = span.tag, skipBytes = skip, copyBytes = copy))
                cursor += copy
            }
        }
        return if (cursor == totalLength) plan else null
    }

    /**
     * Sniffs audio container MIME type from the first bytes of a cached stream (`ftyp` -> `audio/mp4`,
     * EBML `0x1A45DFA3` -> `audio/webm`, `OggS` -> `audio/ogg`, `ID3` / MPEG sync -> `audio/mpeg`),
     * falling back to URL/query hints (`mime=`, `itag=`).
     */
    fun detectAudioMimeFromHeader(header: ByteArray, uriOrMimeHint: String = ""): String {
        if (header.size >= 8 &&
            header[4] == 'f'.code.toByte() &&
            header[5] == 't'.code.toByte() &&
            header[6] == 'y'.code.toByte() &&
            header[7] == 'p'.code.toByte()
        ) {
            return "audio/mp4"
        }
        if (header.size >= 4 &&
            (header[0].toInt() and 0xFF) == 0x1A &&
            (header[1].toInt() and 0xFF) == 0x45 &&
            (header[2].toInt() and 0xFF) == 0xDF &&
            (header[3].toInt() and 0xFF) == 0xA3
        ) {
            return "audio/webm"
        }
        if (header.size >= 4 &&
            header[0] == 'O'.code.toByte() &&
            header[1] == 'g'.code.toByte() &&
            header[2] == 'g'.code.toByte() &&
            header[3] == 'S'.code.toByte()
        ) {
            return "audio/ogg"
        }
        if (header.size >= 3 &&
            header[0] == 'I'.code.toByte() &&
            header[1] == 'D'.code.toByte() &&
            header[2] == '3'.code.toByte()
        ) {
            return "audio/mpeg"
        }

        val lower = uriOrMimeHint.lowercase(Locale.ROOT)
        return when {
            lower.contains("audio/webm") || lower.contains("audio%2fwebm") ||
                lower.contains("itag=251") || lower.contains("itag=250") || lower.contains("itag=249") -> "audio/webm"
            lower.contains("audio/ogg") || lower.contains("audio%2fogg") -> "audio/ogg"
            lower.contains("audio/mpeg") || lower.contains("audio%2fmpeg") -> "audio/mpeg"
            else -> "audio/mp4"
        }
    }
}

/**
 * Pure per-track monotonic token guard ensuring a cancelled or stale download job's cleanup
 * can never overwrite or delete a newer retry job's active state, temp file, or DB row.
 */
class DownloadJobTokenGuard {
    private val counter = AtomicLong(0L)
    private val latestTokens = ConcurrentHashMap<String, Long>()

    fun issueToken(videoId: String): Long {
        val token = counter.incrementAndGet()
        latestTokens[videoId] = token
        return token
    }

    fun isCurrent(videoId: String, token: Long): Boolean {
        return latestTokens[videoId] == token
    }

    fun invalidateAll() {
        latestTokens.keys.forEach { key ->
            latestTokens[key] = counter.incrementAndGet()
        }
    }
}

/**
 * Pure debounce & single-flight gate for background auto-download sweeps (unit-tested independently).
 */
object AutoDownloadSweepGate {
    const val DEFAULT_DEBOUNCE_MS: Long = 3L * 60_000L

    fun shouldRunSweep(
        nowMs: Long,
        lastSweepMs: Long,
        debounceMs: Long = DEFAULT_DEBOUNCE_MS,
        force: Boolean = false,
        isRunning: Boolean = false
    ): Boolean {
        if (isRunning) return false
        if (force) return true
        if (lastSweepMs <= 0L) return true
        return (nowMs - lastSweepMs) >= debounceMs
    }
}

/**
 * Pure policy making MANUAL download origin sticky (unit-tested independently).
 * - Any manual request (`requestedIsAutoDownload == false`) produces MANUAL (`false`).
 * - Any track previously downloaded manually (`existingIsAutoDownload == false`) stays MANUAL
 *   even if re-downloaded during an auto-download sweep.
 * - Manually requesting an already-completed AUTO download promotes it to MANUAL so Smart prune
 *   can never delete it.
 */
object DownloadOriginPolicy {
    fun resolveIsAutoDownload(
        existingIsAutoDownload: Boolean?,
        requestedIsAutoDownload: Boolean
    ): Boolean {
        if (!requestedIsAutoDownload) return false
        if (existingIsAutoDownload == false) return false
        return true
    }

    fun shouldPromoteCompletedToManual(
        existingIsAutoDownload: Boolean?,
        requestedIsAutoDownload: Boolean
    ): Boolean = !requestedIsAutoDownload && existingIsAutoDownload == true
}

/**
 * Snapshot of verified offline-download badge IDs computed strictly off the main thread.
 */
data class DownloadBadgeState(
    val completedIds: Set<String> = emptySet(),
    val downloadingIds: Set<String> = emptySet()
)

/**
 * Caches file-readability checks keyed by (videoId, localPath, sizeBytes, downloadedAt) so
 * frequent download progress ticks never re-stat unchanged completed files on SD/internal storage.
 */
class DownloadBadgeStateCache {
    private data class CacheKey(
        val localPath: String,
        val sizeBytes: Long,
        val downloadedAt: Long
    )

    private val readabilityByTrack = ConcurrentHashMap<String, Pair<CacheKey, Boolean>>()

    fun computeBadgeState(
        downloads: List<DownloadedTrackEntity>,
        checkFileReadable: (String) -> Boolean
    ): DownloadBadgeState {
        val activeTrackIds = HashSet<String>(downloads.size)
        val completed = HashSet<String>()
        val downloading = HashSet<String>()

        downloads.forEach { entity ->
            activeTrackIds.add(entity.videoId)
            when (entity.status) {
                DownloadStatus.DOWNLOADING -> {
                    readabilityByTrack.remove(entity.videoId)
                    downloading.add(entity.videoId)
                }
                DownloadStatus.COMPLETED -> {
                    val key = CacheKey(
                        localPath = entity.localPath,
                        sizeBytes = entity.sizeBytes,
                        downloadedAt = entity.downloadedAt
                    )
                    val cached = readabilityByTrack[entity.videoId]
                    val isReadable = if (cached != null && cached.first == key) {
                        cached.second
                    } else {
                        val verified = entity.localPath.isNotBlank() && checkFileReadable(entity.localPath)
                        readabilityByTrack[entity.videoId] = key to verified
                        verified
                    }
                    if (isReadable) {
                        completed.add(entity.videoId)
                    }
                }
                else -> {
                    readabilityByTrack.remove(entity.videoId)
                }
            }
        }

        // Drop cache entries for deleted/pruned tracks
        readabilityByTrack.keys.retainAll(activeTrackIds)

        return DownloadBadgeState(
            completedIds = completed,
            downloadingIds = downloading
        )
    }

    fun invalidate(videoId: String) {
        readabilityByTrack.remove(videoId)
    }

    fun clear() {
        readabilityByTrack.clear()
    }
}

/**
 * Manages offline audio downloads to either Internal app storage or External SD Card
 * via `ContextCompat.getExternalFilesDirs(context, null)` — zero extra runtime permissions
 * required on Android 8.1+ (API 26) through Android 15+.
 */
class OfflineDownloadManager(
    private val context: Context,
    private val downloadedTrackDao: DownloadedTrackDao,
    private val preferencesRepository: PreferencesRepository,
    private val streamExtractor: StreamExtractor
) {
    private class ActiveDownloadHandle(
        val token: Long,
        @Volatile var job: Job? = null,
        @Volatile var tempFile: File? = null,
        @Volatile var cancelled: Boolean = false,
        @Volatile var promotedToManual: Boolean = false
    ) {
        private val activeCalls: MutableSet<Call> = ConcurrentHashMap.newKeySet()

        fun registerCall(call: Call) {
            if (cancelled) {
                call.cancel()
            } else {
                activeCalls.add(call)
                if (cancelled) {
                    activeCalls.remove(call)
                    call.cancel()
                }
            }
        }

        fun unregisterCall(call: Call) {
            activeCalls.remove(call)
        }

        fun cancelAllCalls() {
            cancelled = true
            val snapshot = activeCalls.toList()
            activeCalls.clear()
            snapshot.forEach { runCatching { it.cancel() } }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tokenGuard = DownloadJobTokenGuard()
    private val activeDownloads = ConcurrentHashMap<String, ActiveDownloadHandle>()
    private val trackMutexes = ConcurrentHashMap<String, Mutex>()
    private val pendingDeletes = ConcurrentHashMap.newKeySet<String>()
    private val autoSweepInProgress = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile
    private var lastAutoSweepMs: Long = 0L

    private fun mutexFor(videoId: String): Mutex =
        trackMutexes.computeIfAbsent(videoId) { Mutex() }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val badgeStateCache = DownloadBadgeStateCache()

    val downloadsFlow: Flow<List<DownloadedTrackEntity>> = downloadedTrackDao.observeAll()

    /**
     * Live badge state computed strictly on [Dispatchers.IO] with cached file readability checks
     * so recomposition and download progress ticks never perform disk I/O on the main thread.
     */
    val badgeStateFlow: StateFlow<DownloadBadgeState> = downloadsFlow
        .map { list -> badgeStateCache.computeBadgeState(list, ::isLocalFileReadable) }
        .flowOn(Dispatchers.IO)
        .stateIn(scope, SharingStarted.Eagerly, DownloadBadgeState())

    init {
        scope.launch {
            val stale = downloadedTrackDao.getAll().filter { it.status == DownloadStatus.DOWNLOADING }
            stale.forEach {
                downloadedTrackDao.updateStatus(it.videoId, DownloadStatus.FAILED, 0)
            }
        }
    }

    fun queryStorageSummary(downloads: List<DownloadedTrackEntity> = emptyList()): StorageSummary {
        val dirs = ContextCompat.getExternalFilesDirs(context, null)
        val internalRoot = dirs.getOrNull(0) ?: context.filesDir
        val internalFree = safeFreeBytes(internalRoot)
        val internalInfo = StorageVolumeInfo(
            type = DownloadStorageType.INTERNAL,
            label = "Internal",
            rootPath = internalRoot.absolutePath,
            available = true,
            freeBytes = internalFree
        )

        val sdRoot = dirs.drop(1).firstOrNull { dir ->
            dir != null &&
                runCatching { Environment.getExternalStorageState(dir) == Environment.MEDIA_MOUNTED }.getOrDefault(false) &&
                runCatching { dir.exists() || dir.mkdirs() }.getOrDefault(false) &&
                dir.canWrite()
        }
        val sdInfo = if (sdRoot != null) {
            StorageVolumeInfo(
                type = DownloadStorageType.SD_CARD,
                label = "SD Card",
                rootPath = sdRoot.absolutePath,
                available = true,
                freeBytes = safeFreeBytes(sdRoot)
            )
        } else {
            StorageVolumeInfo(
                type = DownloadStorageType.SD_CARD,
                label = "SD Card",
                rootPath = null,
                available = false,
                freeBytes = 0L
            )
        }

        val usedBytes = downloads
            .filter { it.status == DownloadStatus.COMPLETED }
            .sumOf { it.sizeBytes.coerceAtLeast(0L) }

        return StorageSummary(
            internal = internalInfo,
            sdCard = sdInfo,
            totalUsedBytes = usedBytes
        )
    }

    fun resolveTargetStorage(allowInternalFallback: Boolean = false): StorageResolutionResult {
        val preferred = preferencesRepository.preferences.value.downloadStorageType
        return DownloadStorageHelper.resolveDownloadVolume(
            preferred = preferred,
            summary = queryStorageSummary(),
            allowInternalFallback = allowInternalFallback
        )
    }

    suspend fun resolveOfflinePlaybackDecision(videoId: String): OfflinePlaybackDecision = withContext(Dispatchers.IO) {
        val record = downloadedTrackDao.getByVideoId(videoId)
        val fileReadable = record?.localPath?.takeIf { it.isNotBlank() }?.let { path ->
            isLocalFileReadable(path)
        } ?: false
        DownloadStorageHelper.decidePlaybackSource(record, fileReadable)
    }

    fun isLocalFileReadable(localPath: String): Boolean {
        if (localPath.isBlank()) return false
        val file = File(localPath)
        return runCatching { file.exists() && file.isFile && file.canRead() && file.length() > 0L }.getOrDefault(false)
    }

    fun isOnWifiOrUnmetered(): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                ?: return@runCatching true
            val network = cm.activeNetwork ?: return@runCatching false
            val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }.getOrDefault(true)
    }

    fun isNetworkAllowedForDownload(): Boolean {
        val wifiOnly = preferencesRepository.preferences.value.downloadWifiOnly
        return DownloadStorageHelper.canDownloadOnNetwork(
            wifiOnly = wifiOnly,
            isOnWifiOrUnmetered = isOnWifiOrUnmetered()
        )
    }

    fun downloadTrack(
        track: Track,
        allowInternalFallback: Boolean = false,
        isAutoDownload: Boolean = false
    ): Boolean {
        if (track.id.isBlank()) return false
        if (!isNetworkAllowedForDownload()) return false
        val existingHandle = activeDownloads[track.id]
        if (existingHandle != null && !existingHandle.cancelled && existingHandle.job?.isActive == true) {
            if (!isAutoDownload) {
                existingHandle.promotedToManual = true
                scope.launch {
                    mutexFor(track.id).withLock {
                        downloadedTrackDao.markAsManual(track.id)
                    }
                }
            }
            return true
        }

        val storageResult = resolveTargetStorage(allowInternalFallback = allowInternalFallback)
        val chosenVolume = (storageResult as? StorageResolutionResult.Ready)?.volume ?: return false

        val myToken = tokenGuard.issueToken(track.id)
        val handle = ActiveDownloadHandle(token = myToken, promotedToManual = !isAutoDownload)
        activeDownloads[track.id] = handle

        val job = scope.launch {
            val mutex = mutexFor(track.id)
            var shouldProceed = true
            var effectiveIsAuto = isAutoDownload
            mutex.withLock {
                if (!tokenGuard.isCurrent(track.id, myToken) || handle.cancelled) {
                    shouldProceed = false
                    return@withLock
                }
                if (pendingDeletes.remove(track.id)) {
                    val prev = downloadedTrackDao.getByVideoId(track.id)
                    prev?.localPath?.takeIf { it.isNotBlank() }?.let { path ->
                        runCatching { File(path).delete() }
                    }
                    downloadedTrackDao.deleteByVideoId(track.id)
                }

                val existing = downloadedTrackDao.getByVideoId(track.id)
                val existingReadable = existing?.localPath?.let(::isLocalFileReadable) == true
                effectiveIsAuto = DownloadOriginPolicy.resolveIsAutoDownload(
                    existingIsAutoDownload = existing?.isAutoDownload,
                    requestedIsAutoDownload = isAutoDownload
                )
                if (DownloadStorageHelper.shouldSkipCompletedDownload(existing, existingReadable)) {
                    if (DownloadOriginPolicy.shouldPromoteCompletedToManual(existing?.isAutoDownload, isAutoDownload)) {
                        downloadedTrackDao.markAsManual(track.id)
                    }
                    // Already downloaded and readable offline — never overwrite or re-download.
                    shouldProceed = false
                    return@withLock
                }

                // Safe to insert/update DOWNLOADING row only when there is no valid completed copy.
                downloadedTrackDao.upsert(
                    DownloadedTrackEntity(
                        videoId = track.id,
                        title = track.title.ifBlank { "Untitled" },
                        artist = track.artist,
                        durationMs = track.durationMs,
                        artworkUrl = track.thumbUrl,
                        storageType = chosenVolume.type.name,
                        localPath = "",
                        mimeType = "audio/mp4",
                        sizeBytes = 0L,
                        status = DownloadStatus.DOWNLOADING,
                        progress = 0,
                        downloadedAt = System.currentTimeMillis(),
                        isAutoDownload = effectiveIsAuto && !handle.promotedToManual
                    )
                )
            }
            if (!shouldProceed) return@launch

            val rootPath = chosenVolume.rootPath ?: context.filesDir.absolutePath
            val downloadsDir = File(rootPath, DOWNLOADS_DIR_NAME).apply { mkdirs() }
            val totalStartMs = System.currentTimeMillis()

            var tempFile: File? = null
            try {
                ensureActive()
                if (handle.cancelled || !tokenGuard.isCurrent(track.id, myToken)) {
                    throw CancellationException("Download cancelled before start")
                }

                // 1) Fast path: reuse complete contiguous ExoPlayer SimpleCache entry ("${track.id}_a")
                val cacheKey = "${track.id}_a"
                val cachedMime = MediaCacheManager.inspectCompleteCachedMime(context, cacheKey)
                if (cachedMime != null) {
                    val cachedExt = DownloadStorageHelper.extensionForMime(cachedMime)
                    val finalFile = File(downloadsDir, "${track.id}.$cachedExt")
                    val candidateTemp = File(downloadsDir, "${track.id}.$cachedExt.$myToken.tmp")
                    if (candidateTemp.exists()) candidateTemp.delete()
                    tempFile = candidateTemp
                    handle.tempFile = candidateTemp

                    val copyResult = FileOutputStream(candidateTemp).use { out ->
                        MediaCacheManager.tryCopyCompleteCachedTrack(
                            context = context,
                            cacheKey = cacheKey,
                            outputStream = out,
                            onCancelCheck = { !isActive || handle.cancelled || !tokenGuard.isCurrent(track.id, myToken) }
                        )
                    }
                    if (!isActive || handle.cancelled || !tokenGuard.isCurrent(track.id, myToken)) {
                        throw CancellationException("Download cancelled during cache copy")
                    }
                    if (copyResult != null && copyResult.bytesCopied > 0L) {
                        val elapsedMs = (System.currentTimeMillis() - totalStartMs).coerceAtLeast(1L)
                        Log.i(
                            TAG,
                            "track=${track.id} source=media_cache bytes=${copyResult.bytesCopied} " +
                                "mime=${copyResult.detectedMimeType} elapsedMs=$elapsedMs storage=${chosenVolume.type.name}"
                        )
                        commitCompletedDownload(
                            track = track,
                            tempFile = candidateTemp,
                            finalFile = finalFile,
                            chosenVolume = chosenVolume,
                            durationMs = track.durationMs,
                            mimeType = copyResult.detectedMimeType,
                            effectiveIsAuto = effectiveIsAuto,
                            handle = handle,
                            myToken = myToken,
                            mutex = mutex
                        )
                        return@launch
                    } else {
                        runCatching { candidateTemp.delete() }
                        tempFile = null
                        handle.tempFile = null
                    }
                }

                // 2) Extract stream URL (reuses in-memory StreamExtractor cache when available)
                val resolveStartMs = System.currentTimeMillis()
                val dataSaver = preferencesRepository.preferences.value.dataSaver
                val resolved = streamExtractor.resolve(
                    track = track,
                    dataSaver = dataSaver,
                    excludedClients = emptySet(),
                    bypassCache = false
                ).getOrThrow()
                val resolveMs = (System.currentTimeMillis() - resolveStartMs).coerceAtLeast(0L)

                ensureActive()
                if (handle.cancelled || !tokenGuard.isCurrent(track.id, myToken)) {
                    throw CancellationException("Download cancelled after resolve")
                }

                val resolvedUrl = resolved.audioUri.toString()
                val cParam = GoogleVideoChunkHelper.extractQueryParam(resolvedUrl, "c").orEmpty()
                val itag = GoogleVideoChunkHelper.extractQueryParam(resolvedUrl, "itag").orEmpty()
                val urlClen = OfflineDownloadChunkHelper.resolveTotalContentLength(resolvedUrl)
                Log.i(
                    TAG,
                    "track=${track.id} client=${resolved.clientId.label} c=$cParam itag=$itag " +
                        "mime=${resolved.mimeType} clen=$urlClen resolveMs=$resolveMs storage=${chosenVolume.type.name}"
                )

                val ext = DownloadStorageHelper.extensionForMime(resolved.mimeType)
                val finalFile = File(downloadsDir, "${track.id}.$ext")
                // Token-scoped temp filename ensures an old job can never delete a newer job's temp file
                val activeTemp = File(downloadsDir, "${track.id}.$ext.$myToken.tmp")
                if (activeTemp.exists()) activeTemp.delete()
                tempFile = activeTemp
                handle.tempFile = activeTemp

                val transferStartMs = System.currentTimeMillis()
                val lastReportedPct = AtomicInteger(-1)
                val transfer = downloadResolvedStreamToOutput(
                    trackId = track.id,
                    resolvedUrl = resolvedUrl,
                    userAgent = resolved.userAgent,
                    headers = resolved.headers,
                    isCancelled = { !isActive || handle.cancelled || !tokenGuard.isCurrent(track.id, myToken) },
                    registerCall = handle::registerCall,
                    unregisterCall = handle::unregisterCall,
                    outputProvider = { FileOutputStream(activeTemp, false) },
                    onProgress = { pct, bytes ->
                        val prev = lastReportedPct.get()
                        if (pct != prev && (pct - prev >= 4 || prev < 0)) {
                            if (lastReportedPct.compareAndSet(prev, pct) &&
                                tokenGuard.isCurrent(track.id, myToken) &&
                                !handle.cancelled
                            ) {
                                downloadedTrackDao.updateProgress(track.id, pct, bytes)
                            }
                        }
                    }
                )
                val transferMs = (System.currentTimeMillis() - transferStartMs).coerceAtLeast(1L)
                val totalMs = (System.currentTimeMillis() - totalStartMs).coerceAtLeast(1L)
                val avgKBps = (transfer.bytesWritten * 1000L / 1024L) / transferMs
                Log.i(
                    TAG,
                    "track=${track.id} mode=${transfer.mode} bytes=${transfer.bytesWritten} " +
                        "transferMs=$transferMs totalMs=$totalMs avgKBps=$avgKBps"
                )

                if (!isActive || handle.cancelled || !tokenGuard.isCurrent(track.id, myToken)) {
                    throw CancellationException("Download cancelled before commit")
                }
                if (transfer.bytesWritten <= 0L) {
                    throw IllegalStateException("Downloaded 0 bytes")
                }

                commitCompletedDownload(
                    track = track,
                    tempFile = activeTemp,
                    finalFile = finalFile,
                    chosenVolume = chosenVolume,
                    durationMs = resolved.durationMs.takeIf { it > 0L } ?: track.durationMs,
                    mimeType = resolved.mimeType.ifBlank { "audio/mp4" },
                    effectiveIsAuto = effectiveIsAuto,
                    handle = handle,
                    myToken = myToken,
                    mutex = mutex
                )
            } catch (ce: CancellationException) {
                runCatching { tempFile?.delete() }
                // Only touch DB/orphans if no newer job/action superseded this token
                if (tokenGuard.isCurrent(track.id, myToken)) {
                    mutex.withLock {
                        if (tokenGuard.isCurrent(track.id, myToken)) {
                            cleanupOrphanTempFiles(track.id)
                            downloadedTrackDao.deleteByVideoId(track.id)
                        }
                    }
                }
                throw ce
            } catch (err: Exception) {
                Log.w(TAG, "track=${track.id} failed: ${err.message ?: err.javaClass.simpleName}")
                runCatching { tempFile?.delete() }
                mutex.withLock {
                    if (tokenGuard.isCurrent(track.id, myToken)) {
                        if (handle.cancelled || !coroutineContext.isActive) {
                            // OkHttp Call.cancel() surfaces as IOException("Canceled") — clean up completely
                            cleanupOrphanTempFiles(track.id)
                            downloadedTrackDao.deleteByVideoId(track.id)
                        } else {
                            downloadedTrackDao.updateStatus(track.id, DownloadStatus.FAILED, 0)
                        }
                    }
                }
            } finally {
                // Reference-equality removal guarantees a stale job NEVER removes a newer job's handle
                activeDownloads.remove(track.id, handle)
            }
        }
        handle.job = job
        return true
    }

    private suspend fun commitCompletedDownload(
        track: Track,
        tempFile: File,
        finalFile: File,
        chosenVolume: StorageVolumeInfo,
        durationMs: Long,
        mimeType: String,
        effectiveIsAuto: Boolean,
        handle: ActiveDownloadHandle,
        myToken: Long,
        mutex: Mutex
    ) {
        // Atomically swap tempFile -> finalFile & commit DB under per-track mutex
        mutex.withLock {
            if (handle.cancelled || !tokenGuard.isCurrent(track.id, myToken)) {
                runCatching { tempFile.delete() }
                throw CancellationException("Download superseded before commit")
            }
            if (finalFile.exists()) finalFile.delete()
            if (!tempFile.renameTo(finalFile)) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }

            downloadedTrackDao.upsert(
                DownloadedTrackEntity(
                    videoId = track.id,
                    title = track.title.ifBlank { "Untitled" },
                    artist = track.artist,
                    durationMs = durationMs,
                    artworkUrl = track.thumbUrl,
                    storageType = chosenVolume.type.name,
                    localPath = finalFile.absolutePath,
                    mimeType = mimeType.ifBlank { "audio/mp4" },
                    sizeBytes = finalFile.length(),
                    status = DownloadStatus.COMPLETED,
                    progress = 100,
                    downloadedAt = System.currentTimeMillis(),
                    isAutoDownload = effectiveIsAuto && !handle.promotedToManual
                )
            )
        }
    }

    private data class TransferResult(
        val bytesWritten: Long,
        val mode: String
    )

    private class ChunkFallbackException(
        val httpCode: Int?,
        val chunkIndex: Int,
        message: String
    ) : Exception(message)

    /**
     * Downloads a resolved audio stream using:
     * 1) Fast parallel bounded `&range=start-end` chunks (up to 3 workers, 1 MB chunks) merged
     *    sequentially into a 64 KB [BufferedOutputStream] for non-`VISIONOS` googlevideo streams
     *    with known content length.
     * 2) Clean single-request fallback (`&range=0-<clen-1>`, then un-ranged if 403/416) for
     *    `c=VISIONOS`, unknown length, non-googlevideo URLs, or any chunk HTTP 403/416.
     */
    private suspend fun downloadResolvedStreamToOutput(
        trackId: String,
        resolvedUrl: String,
        userAgent: String,
        headers: Map<String, String>,
        isCancelled: () -> Boolean,
        registerCall: (Call) -> Unit,
        unregisterCall: (Call) -> Unit,
        outputProvider: () -> OutputStream,
        onProgress: suspend (pct: Int, bytesWritten: Long) -> Unit = { _, _ -> }
    ): TransferResult {
        val knownTotalBytes = OfflineDownloadChunkHelper.resolveTotalContentLength(resolvedUrl)
        val useParallelChunks = OfflineDownloadChunkHelper.shouldUseRangedChunks(resolvedUrl, knownTotalBytes)
        val isVisionOs = GoogleVideoChunkHelper.isVisionOsClientParam(
            GoogleVideoChunkHelper.extractQueryParam(resolvedUrl, "c")
        )

        if (useParallelChunks) {
            val chunks = OfflineDownloadChunkHelper.partitionRanges(
                totalBytes = knownTotalBytes,
                chunkSizeBytes = OfflineDownloadChunkHelper.DEFAULT_CHUNK_SIZE_BYTES
            )
            if (chunks.isNotEmpty()) {
                try {
                    val bytes = downloadChunksSequentiallyMerged(
                        chunks = chunks,
                        baseUrl = resolvedUrl,
                        totalBytes = knownTotalBytes,
                        userAgent = userAgent,
                        headers = headers,
                        isVisionOs = isVisionOs,
                        isCancelled = isCancelled,
                        registerCall = registerCall,
                        unregisterCall = unregisterCall,
                        outputProvider = outputProvider,
                        onProgress = onProgress
                    )
                    return TransferResult(bytesWritten = bytes, mode = "ranged_${minOf(chunks.size, OfflineDownloadChunkHelper.DEFAULT_PARALLEL_WORKERS)}x")
                } catch (fb: ChunkFallbackException) {
                    if (isCancelled()) throw CancellationException("Download cancelled during ranged chunk fallback")
                    Log.w(
                        TAG,
                        "track=$trackId ranged chunk ${fb.chunkIndex} fallback (http=${fb.httpCode ?: -1}): ${fb.message}"
                    )
                }
            }
        }

        val fallbackMode = if (useParallelChunks) "single_fallback" else if (isVisionOs) "single_visionos" else "single"
        val isGoogleVideo = GoogleVideoChunkHelper.isGoogleVideoPlaybackUrl(resolvedUrl)
        val singleUrl = if (isGoogleVideo) {
            GoogleVideoChunkHelper.buildSingleFullTrackUrl(resolvedUrl, knownTotalBytes)
        } else {
            resolvedUrl
        }
        return try {
            val bytes = downloadSingleRequestStream(
                targetUrl = singleUrl,
                expectedTotalBytes = knownTotalBytes,
                userAgent = userAgent,
                headers = headers,
                isCancelled = isCancelled,
                registerCall = registerCall,
                unregisterCall = unregisterCall,
                outputProvider = outputProvider,
                onProgress = onProgress
            )
            TransferResult(bytesWritten = bytes, mode = fallbackMode)
        } catch (fb: ChunkFallbackException) {
            val alternateUrl = GoogleVideoChunkHelper.buildSingleFullTrackFallbackUrl(
                originalUrl = resolvedUrl,
                failedUrl = singleUrl,
                contentLength = knownTotalBytes
            )
            if (!isGoogleVideo || alternateUrl == null || isCancelled()) {
                throw IllegalStateException(fb.message, fb)
            }
            Log.w(TAG, "track=$trackId single request got HTTP ${fb.httpCode ?: -1}; retrying alternate byte-0 range mode")
            val bytes = downloadSingleRequestStream(
                targetUrl = alternateUrl,
                expectedTotalBytes = knownTotalBytes,
                userAgent = userAgent,
                headers = headers,
                isCancelled = isCancelled,
                registerCall = registerCall,
                unregisterCall = unregisterCall,
                outputProvider = outputProvider,
                onProgress = onProgress
            )
            TransferResult(bytesWritten = bytes, mode = "single_alternate_fallback")
        }
    }

    private suspend fun downloadChunksSequentiallyMerged(
        chunks: List<OfflineDownloadChunkHelper.ByteRangeChunk>,
        baseUrl: String,
        totalBytes: Long,
        userAgent: String,
        headers: Map<String, String>,
        isVisionOs: Boolean,
        isCancelled: () -> Boolean,
        registerCall: (Call) -> Unit,
        unregisterCall: (Call) -> Unit,
        outputProvider: () -> OutputStream,
        onProgress: suspend (pct: Int, bytesWritten: Long) -> Unit
    ): Long = coroutineScope {
        val windowSize = minOf(OfflineDownloadChunkHelper.DEFAULT_PARALLEL_WORKERS, chunks.size)
        val queue = ArrayDeque<Pair<OfflineDownloadChunkHelper.ByteRangeChunk, Deferred<ByteArray>>>(windowSize)
        var nextLaunchIdx = 0

        val localCalls = ConcurrentHashMap.newKeySet<Call>()
        fun launchNext() {
            val chunk = chunks[nextLaunchIdx++]
            val deferred = async(Dispatchers.IO) {
                fetchChunkBytes(
                    chunk = chunk,
                    baseUrl = baseUrl,
                    userAgent = userAgent,
                    headers = headers,
                    isVisionOs = isVisionOs,
                    isCancelled = isCancelled,
                    registerCall = { call ->
                        localCalls.add(call)
                        registerCall(call)
                    },
                    unregisterCall = { call ->
                        localCalls.remove(call)
                        unregisterCall(call)
                    }
                )
            }
            queue.addLast(chunk to deferred)
        }

        try {
            repeat(windowSize) { launchNext() }

            var writtenTotal = 0L
            outputProvider().use { rawOut ->
                BufferedOutputStream(rawOut, OfflineDownloadChunkHelper.IO_BUFFER_SIZE_BYTES).use { buffered ->
                    while (queue.isNotEmpty()) {
                        if (isCancelled()) {
                            throw CancellationException("Download cancelled during chunk merge")
                        }
                        val (_, deferred) = queue.removeFirst()
                        val bytes = deferred.await()
                        if (isCancelled()) {
                            throw CancellationException("Download cancelled before chunk write")
                        }
                        buffered.write(bytes)
                        writtenTotal += bytes.size
                        val pct = OfflineDownloadChunkHelper.computeProgressPct(writtenTotal, totalBytes)
                        onProgress(pct, writtenTotal)
                        if (nextLaunchIdx < chunks.size) {
                            launchNext()
                        }
                    }
                    buffered.flush()
                }
            }
            if (writtenTotal != totalBytes) {
                throw ChunkFallbackException(
                    httpCode = null,
                    chunkIndex = chunks.lastIndex,
                    message = "Incomplete ranged merge ($writtenTotal/$totalBytes bytes)"
                )
            }
            writtenTotal
        } catch (t: Throwable) {
            queue.forEach { (_, d) -> d.cancel() }
            localCalls.toList().forEach { runCatching { it.cancel() } }
            throw t
        }
    }

    private fun fetchChunkBytes(
        chunk: OfflineDownloadChunkHelper.ByteRangeChunk,
        baseUrl: String,
        userAgent: String,
        headers: Map<String, String>,
        isVisionOs: Boolean,
        isCancelled: () -> Boolean,
        registerCall: (Call) -> Unit,
        unregisterCall: (Call) -> Unit
    ): ByteArray {
        val chunkUrl = GoogleVideoChunkHelper.buildGoogleVideoRangeUrl(baseUrl, chunk.startByte, chunk.endByte)
        val request = buildSanitizedRequest(chunkUrl, userAgent, headers)
        val call = httpClient.newCall(request)
        registerCall(call)
        try {
            if (isCancelled()) {
                call.cancel()
                throw CancellationException("Download cancelled before chunk ${chunk.index}")
            }
            call.execute().use { response ->
                val code = response.code
                if (code != 200 && code != 206) {
                    val action = OfflineDownloadChunkHelper.decideFallbackOnChunkHttpError(
                        httpCode = code,
                        isVisionOs = isVisionOs,
                        chunkIndex = chunk.index
                    )
                    if (action == OfflineDownloadChunkHelper.DownloadFallbackAction.SINGLE_REQUEST_FALLBACK) {
                        throw ChunkFallbackException(code, chunk.index, "HTTP $code on ranged chunk")
                    }
                    throw IllegalStateException("Download chunk ${chunk.index} HTTP $code")
                }
                val body = response.body ?: throw IllegalStateException("Empty body on chunk ${chunk.index}")
                val declaredLen = body.contentLength()
                if (declaredLen > chunk.expectedLength) {
                    throw ChunkFallbackException(code, chunk.index, "Server ignored range param ($declaredLen > ${chunk.expectedLength})")
                }
                val expectedInt = chunk.expectedLength.toInt()
                val out = ByteArrayOutputStream(expectedInt.coerceAtMost(OfflineDownloadChunkHelper.DEFAULT_CHUNK_SIZE_BYTES.toInt()))
                val buffer = ByteArray(OfflineDownloadChunkHelper.IO_BUFFER_SIZE_BYTES)
                body.byteStream().use { input ->
                    while (true) {
                        if (isCancelled()) {
                            call.cancel()
                            throw CancellationException("Download cancelled reading chunk ${chunk.index}")
                        }
                        val read = input.read(buffer)
                        if (read == -1) break
                        if (out.size().toLong() + read > chunk.expectedLength) {
                            throw ChunkFallbackException(code, chunk.index, "Chunk exceeded expected byte bound")
                        }
                        out.write(buffer, 0, read)
                    }
                }
                if (out.size().toLong() != chunk.expectedLength) {
                    throw ChunkFallbackException(
                        code,
                        chunk.index,
                        "Short read on chunk ${chunk.index} (${out.size()}/${chunk.expectedLength})"
                    )
                }
                return out.toByteArray()
            }
        } finally {
            unregisterCall(call)
        }
    }

    private suspend fun downloadSingleRequestStream(
        targetUrl: String,
        expectedTotalBytes: Long,
        userAgent: String,
        headers: Map<String, String>,
        isCancelled: () -> Boolean,
        registerCall: (Call) -> Unit,
        unregisterCall: (Call) -> Unit,
        outputProvider: () -> OutputStream,
        onProgress: suspend (pct: Int, bytesWritten: Long) -> Unit
    ): Long {
        val request = buildSanitizedRequest(targetUrl, userAgent, headers)
        val call = httpClient.newCall(request)
        registerCall(call)
        try {
            if (isCancelled()) {
                call.cancel()
                throw CancellationException("Download cancelled before HTTP execute")
            }
            call.execute().use { response ->
                val code = response.code
                if (code == 403 || code == 416) {
                    throw ChunkFallbackException(code, 0, "Download HTTP $code")
                }
                if (!response.isSuccessful) {
                    throw IllegalStateException("Download HTTP $code")
                }
                val body = response.body ?: throw IllegalStateException("Empty download body")
                val totalBytes = body.contentLength().takeIf { it > 0L }
                    ?: OfflineDownloadChunkHelper.parseContentRangeTotal(response.header("Content-Range")).takeIf { it > 0L }
                    ?: expectedTotalBytes
                var downloadedBytes = 0L
                val buffer = ByteArray(OfflineDownloadChunkHelper.IO_BUFFER_SIZE_BYTES)
                outputProvider().use { rawOut ->
                    BufferedOutputStream(rawOut, OfflineDownloadChunkHelper.IO_BUFFER_SIZE_BYTES).use { buffered ->
                        body.byteStream().use { input ->
                            while (true) {
                                if (isCancelled()) {
                                    call.cancel()
                                    throw CancellationException("Download cancelled mid-stream")
                                }
                                val read = input.read(buffer)
                                if (read == -1) break
                                buffered.write(buffer, 0, read)
                                downloadedBytes += read
                                val pct = OfflineDownloadChunkHelper.computeProgressPct(downloadedBytes, totalBytes)
                                onProgress(pct, downloadedBytes)
                            }
                        }
                        buffered.flush()
                    }
                }
                return downloadedBytes
            }
        } finally {
            unregisterCall(call)
        }
    }

    private fun buildSanitizedRequest(
        targetUrl: String,
        fallbackUserAgent: String,
        rawHeaders: Map<String, String>
    ): Request {
        val ua = GoogleVideoChunkHelper.resolveMatchingUserAgent(targetUrl, fallbackUserAgent)
        val sanitized = GoogleVideoChunkHelper.sanitizeHeadersForUrl(targetUrl, rawHeaders)
        val reqBuilder = Request.Builder()
            .url(targetUrl)
            .header("User-Agent", ua)
        sanitized.forEach { (k, v) ->
            reqBuilder.header(k, v)
        }
        return reqBuilder.build()
    }

    /**
     * Queues downloads only for tracks that do not already have a COMPLETED readable file.
     * Also promotes any already-completed AUTO download in [tracks] to MANUAL so Smart prune
     * never deletes tracks the user explicitly asked to download.
     * Returns the number of tracks actually scheduled (excluding already-downloaded tracks).
     */
    suspend fun downloadTracksSkippingCompleted(
        tracks: List<Track>,
        allowInternalFallback: Boolean = false
    ): Int = withContext(Dispatchers.IO) {
        if (!isNetworkAllowedForDownload()) return@withContext 0
        val existingById = downloadedTrackDao.getAll().associateBy { it.videoId }
        val uniqueTracks = tracks.filter { it.id.isNotBlank() }.distinctBy { it.id }
        uniqueTracks.forEach { track ->
            val existing = existingById[track.id]
            val readable = existing?.localPath?.let(::isLocalFileReadable) == true
            if (DownloadStorageHelper.shouldSkipCompletedDownload(existing, readable) &&
                DownloadOriginPolicy.shouldPromoteCompletedToManual(existing?.isAutoDownload, requestedIsAutoDownload = false)
            ) {
                mutexFor(track.id).withLock {
                    downloadedTrackDao.markAsManual(track.id)
                }
            }
        }
        val missing = DownloadStorageHelper.filterTracksNeedingDownload(
            tracks = uniqueTracks,
            existingById = existingById,
            isFileReadable = ::isLocalFileReadable
        )
        missing.forEach { track ->
            downloadTrack(track, allowInternalFallback = allowInternalFallback, isAutoDownload = false)
        }
        missing.size
    }

    /**
     * Registers a battery-friendly [android.net.ConnectivityManager.NetworkCallback] that fires
     * [onWifiBecameAvailable] when the device transitions from metered/offline to Wi-Fi/unmetered.
     * Returns a cleanup lambda that unregisters the callback.
     */
    fun registerWifiReconnectObserver(onWifiBecameAvailable: () -> Unit): () -> Unit {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            ?: return {}
        val wasWifi = java.util.concurrent.atomic.AtomicBoolean(isOnWifiOrUnmetered())
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(
                network: android.net.Network,
                networkCapabilities: android.net.NetworkCapabilities
            ) {
                val nowWifi = networkCapabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
                    networkCapabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                if (nowWifi && !wasWifi.getAndSet(true)) {
                    onWifiBecameAvailable()
                } else if (!nowWifi) {
                    wasWifi.set(false)
                }
            }

            override fun onLost(network: android.net.Network) {
                wasWifi.set(isOnWifiOrUnmetered())
            }
        }
        val registered = runCatching {
            cm.registerDefaultNetworkCallback(callback)
            true
        }.getOrDefault(false)
        return if (registered) {
            { runCatching { cm.unregisterNetworkCallback(callback) } }
        } else {
            {}
        }
    }

    /**
     * Runs Recently Played auto-downloads and/or Smart Downloads when enabled and on Wi-Fi/unmetered
     * network. Auto-prunes oldest auto-downloaded tracks when exceeding the configured cap or storage
     * budget, while NEVER deleting user's manual downloads.
     *
     * Idempotent, debounced (unless [force] = true), and guarded against concurrent duplicate sweeps.
     */
    suspend fun syncAutoDownloadsIfEligible(
        recentlyPlayed: List<Track>,
        likedSongs: List<Track>,
        force: Boolean = false
    ): Int = withContext(Dispatchers.IO) {
        val nowMs = System.currentTimeMillis()
        if (!AutoDownloadSweepGate.shouldRunSweep(
                nowMs = nowMs,
                lastSweepMs = lastAutoSweepMs,
                force = force,
                isRunning = autoSweepInProgress.get()
            )
        ) {
            return@withContext 0
        }
        val prefs = preferencesRepository.preferences.value
        if (!prefs.autoDownloadRecentlyPlayed && !prefs.smartDownloadsEnabled) return@withContext 0
        // Smart Downloads always requires Wi-Fi; Recently Played respects downloadWifiOnly
        val onWifi = isOnWifiOrUnmetered()
        if (!DownloadStorageHelper.canDownloadOnNetwork(prefs.downloadWifiOnly, onWifi)) return@withContext 0
        if (prefs.smartDownloadsEnabled && !prefs.autoDownloadRecentlyPlayed && !onWifi) return@withContext 0
        if (resolveTargetStorage(allowInternalFallback = false) !is StorageResolutionResult.Ready) {
            // Never silently fall back to Internal if SD card is chosen but unavailable
            return@withContext 0
        }
        if (!autoSweepInProgress.compareAndSet(false, true)) return@withContext 0

        try {
            val allExisting = downloadedTrackDao.getAll()
            val maxAutoCount = if (prefs.autoDownloadRecentlyPlayed) prefs.autoDownloadRecentCap else 50
            val maxAutoBytes = if (prefs.smartDownloadsEnabled) {
                prefs.smartDownloadBudgetMb.toLong() * 1_048_576L
            } else {
                0L
            }
            val toPrune = DownloadStorageHelper.selectAutoDownloadsToPrune(
                allDownloads = allExisting,
                maxAutoCount = maxAutoCount,
                maxAutoBytes = maxAutoBytes
            )
            toPrune.forEach { oldAuto ->
                oldAuto.localPath.takeIf { it.isNotBlank() }?.let { path ->
                    runCatching { File(path).delete() }
                }
                downloadedTrackDao.deleteByVideoId(oldAuto.videoId)
            }

            val refreshedById = downloadedTrackDao.getAll().associateBy { it.videoId }
            val candidates = DownloadStorageHelper.selectAutoDownloadCandidates(
                recentlyPlayed = recentlyPlayed,
                likedSongs = likedSongs,
                existingById = refreshedById,
                isFileReadable = ::isLocalFileReadable,
                autoDownloadRecentEnabled = prefs.autoDownloadRecentlyPlayed,
                recentCap = prefs.autoDownloadRecentCap,
                smartDownloadsEnabled = prefs.smartDownloadsEnabled && onWifi
            )
            candidates.forEach { track ->
                downloadTrack(track, allowInternalFallback = false, isAutoDownload = true)
            }
            lastAutoSweepMs = System.currentTimeMillis()
            candidates.size
        } finally {
            autoSweepInProgress.set(false)
        }
    }

    fun retryDownload(record: DownloadedTrackEntity, allowInternalFallback: Boolean = false): Boolean {
        return downloadTrack(record.toTrack(), allowInternalFallback = allowInternalFallback, isAutoDownload = false)
    }

    fun cancelDownload(videoId: String) {
        val cancelToken = tokenGuard.issueToken(videoId)
        val handle = activeDownloads.remove(videoId)
        if (handle != null) {
            handle.cancelAllCalls()
            handle.job?.cancel()
            handle.tempFile?.let { f -> runCatching { f.delete() } }
        }
        scope.launch {
            mutexFor(videoId).withLock {
                // If the user already started a new download/retry after cancel, do NOT touch its files or DB row
                if (!tokenGuard.isCurrent(videoId, cancelToken)) return@withLock
                cleanupOrphanTempFiles(videoId)
                val existing = downloadedTrackDao.getByVideoId(videoId)
                val existingReadable = existing?.localPath?.let(::isLocalFileReadable) == true
                if (!DownloadStorageHelper.shouldSkipCompletedDownload(existing, existingReadable)) {
                    downloadedTrackDao.deleteByVideoId(videoId)
                }
            }
        }
    }

    fun deleteDownload(videoId: String) {
        val deleteToken = tokenGuard.issueToken(videoId)
        pendingDeletes.add(videoId)
        val handle = activeDownloads.remove(videoId)
        if (handle != null) {
            handle.cancelAllCalls()
            handle.job?.cancel()
            handle.tempFile?.let { f -> runCatching { f.delete() } }
        }
        scope.launch {
            mutexFor(videoId).withLock {
                // If a newer retry already took over, it will handle removing the old file via pendingDeletes
                if (!tokenGuard.isCurrent(videoId, deleteToken)) return@withLock
                pendingDeletes.remove(videoId)
                val existing = downloadedTrackDao.getByVideoId(videoId)
                existing?.localPath?.takeIf { it.isNotBlank() }?.let { path ->
                    runCatching { File(path).delete() }
                }
                cleanupOrphanTempFiles(videoId)
                downloadedTrackDao.deleteByVideoId(videoId)
            }
        }
    }

    fun clearAllDownloads() {
        tokenGuard.invalidateAll()
        val handles = activeDownloads.values.toList()
        activeDownloads.clear()
        handles.forEach { handle ->
            handle.cancelAllCalls()
            handle.job?.cancel()
            handle.tempFile?.let { f -> runCatching { f.delete() } }
        }
        scope.launch {
            val all = downloadedTrackDao.getAll()
            all.forEach { item ->
                item.localPath.takeIf { it.isNotBlank() }?.let { path ->
                    runCatching { File(path).delete() }
                }
            }
            // Also sweep any leftover files in internal & SD download dirs
            val dirs = ContextCompat.getExternalFilesDirs(context, null)
            dirs.filterNotNull().forEach { root ->
                val dlDir = File(root, DOWNLOADS_DIR_NAME)
                if (dlDir.exists()) {
                    dlDir.listFiles()?.forEach { f -> runCatching { f.delete() } }
                }
            }
            downloadedTrackDao.clearAll()
        }
    }

    private fun cleanupOrphanTempFiles(videoId: String) {
        if (videoId.isBlank()) return
        val dirs = ContextCompat.getExternalFilesDirs(context, null)
        dirs.filterNotNull().forEach { root ->
            val dlDir = File(root, DOWNLOADS_DIR_NAME)
            if (dlDir.exists()) {
                dlDir.listFiles()?.forEach { f ->
                    if (f.name.startsWith("$videoId.") && f.name.endsWith(".tmp")) {
                        runCatching { f.delete() }
                    }
                }
            }
        }
    }

    /**
     * Builds the suggested SAF filename and MIME type for "Save to device" export.
     * Reuses the exact container MIME/extension if a completed offline download already exists.
     */
    suspend fun prepareExportSpec(track: Track): DeviceExportHelper.ExportSpec = withContext(Dispatchers.IO) {
        val existing = downloadedTrackDao.getByVideoId(track.id)
        val readable = existing?.localPath?.takeIf { it.isNotBlank() }?.let { isLocalFileReadable(it) } == true
        if (DownloadStorageHelper.shouldSkipCompletedDownload(existing, readable)) {
            return@withContext DeviceExportHelper.buildExportSpec(track, existing, true)
        }
        val cachedMime = MediaCacheManager.inspectCompleteCachedMime(context, "${track.id}_a")
        if (!cachedMime.isNullOrBlank()) {
            val ext = DownloadStorageHelper.extensionForMime(cachedMime)
            return@withContext DeviceExportHelper.ExportSpec(
                suggestedFilename = DeviceExportHelper.sanitizeFilename(track.artist, track.title, ext),
                mimeType = DeviceExportHelper.mimeTypeForExtension(ext)
            )
        }
        DeviceExportHelper.buildExportSpec(track, existing, false)
    }

    /**
     * Exports [track] to a user-picked SAF [destinationUri].
     * - If an offline downloaded file already exists and is readable, copies it directly (zero extra data).
     * - Else if a complete `SimpleCache` entry exists, copies it directly (zero extra data).
     * - Otherwise downloads via fast bounded range chunks + 64 KB [BufferedOutputStream].
     * - Strictly separate from the app's offline Downloads DB and Smart prune logic.
     */
    suspend fun exportTrackToUri(
        track: Track,
        destinationUri: android.net.Uri
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val existing = downloadedTrackDao.getByVideoId(track.id)
            val localFile = existing
                ?.takeIf { it.status == DownloadStatus.COMPLETED && it.localPath.isNotBlank() }
                ?.localPath
                ?.let { File(it) }
                ?.takeIf { it.exists() && it.canRead() && it.length() > 0L }

            if (localFile != null) {
                val outputStream = context.contentResolver.openOutputStream(destinationUri, "wt")
                    ?: context.contentResolver.openOutputStream(destinationUri, "w")
                    ?: throw IllegalStateException("Couldn't open destination file")
                val copied = outputStream.use { rawOut ->
                    BufferedOutputStream(rawOut, OfflineDownloadChunkHelper.IO_BUFFER_SIZE_BYTES).use { buffered ->
                        var total = 0L
                        localFile.inputStream().use { input ->
                            val buffer = ByteArray(OfflineDownloadChunkHelper.IO_BUFFER_SIZE_BYTES)
                            while (true) {
                                ensureActive()
                                val read = input.read(buffer)
                                if (read <= 0) break
                                buffered.write(buffer, 0, read)
                                total += read
                            }
                        }
                        buffered.flush()
                        if (total <= 0L) throw IllegalStateException("Source offline file is empty")
                        total
                    }
                }
                postDeviceExportCompleteNotification(track, copied)
                return@runCatching copied
            }

            // Fast path: reuse complete SimpleCache entry if already cached during playback
            val cacheKey = "${track.id}_a"
            val cachedMime = MediaCacheManager.inspectCompleteCachedMime(context, cacheKey)
            if (cachedMime != null) {
                val outputStream = context.contentResolver.openOutputStream(destinationUri, "wt")
                    ?: context.contentResolver.openOutputStream(destinationUri, "w")
                if (outputStream != null) {
                    val copied = outputStream.use { out ->
                        MediaCacheManager.tryCopyCompleteCachedTrack(
                            context = context,
                            cacheKey = cacheKey,
                            outputStream = out,
                            onCancelCheck = { !coroutineContext.isActive }
                        )
                    }
                    if (copied != null && copied.bytesCopied > 0L) {
                        Log.i(TAG, "export track=${track.id} source=media_cache bytes=${copied.bytesCopied}")
                        postDeviceExportCompleteNotification(track, copied.bytesCopied)
                        return@runCatching copied.bytesCopied
                    }
                }
            }

            val dataSaver = preferencesRepository.preferences.value.dataSaver
            val resolved = streamExtractor.resolve(
                track = track,
                dataSaver = dataSaver,
                excludedClients = emptySet(),
                bypassCache = false
            ).getOrThrow()

            val exportCalls = ConcurrentHashMap.newKeySet<Call>()
            val transfer = try {
                downloadResolvedStreamToOutput(
                    trackId = "export_${track.id}",
                    resolvedUrl = resolved.audioUri.toString(),
                    userAgent = resolved.userAgent,
                    headers = resolved.headers,
                    isCancelled = { !coroutineContext.isActive },
                    registerCall = { exportCalls.add(it) },
                    unregisterCall = { exportCalls.remove(it) },
                    outputProvider = {
                        context.contentResolver.openOutputStream(destinationUri, "wt")
                            ?: context.contentResolver.openOutputStream(destinationUri, "w")
                            ?: throw IllegalStateException("Couldn't open destination file")
                    }
                )
            } catch (t: Throwable) {
                exportCalls.toList().forEach { runCatching { it.cancel() } }
                throw t
            }
            if (transfer.bytesWritten <= 0L) throw IllegalStateException("Downloaded stream was empty")
            Log.i(TAG, "export track=${track.id} mode=${transfer.mode} bytes=${transfer.bytesWritten}")
            postDeviceExportCompleteNotification(track, transfer.bytesWritten)
            transfer.bytesWritten
        }
    }

    private fun postDeviceExportCompleteNotification(track: Track, bytesWritten: Long) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
                ?: return
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                val channel = android.app.NotificationChannel(
                    CHANNEL_DOWNLOADS,
                    "Downloads",
                    android.app.NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Completion alerts when audio files finish saving to your device"
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                }
                nm.createNotificationChannel(channel)
            }
            val openIntent = android.app.PendingIntent.getActivity(
                context,
                401,
                android.content.Intent(context, com.listen.samebeat.MainActivity::class.java).apply {
                    flags = android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
            )
            val label = DeviceExportHelper.formatSavedTrackLabel(track)
            val sizeLabel = DownloadStorageHelper.formatBytes(bytesWritten)
            val notif = androidx.core.app.NotificationCompat.Builder(context, CHANNEL_DOWNLOADS)
                .setSmallIcon(com.listen.samebeat.R.drawable.ic_notification_samebeat)
                .setContentTitle("Saved to device")
                .setContentText("$label ($sizeLabel)")
                .setColor(android.graphics.Color.parseColor("#10B981"))
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setPriority(androidx.core.app.NotificationCompat.PRIORITY_LOW)
                .setContentIntent(openIntent)
                .build()
            val notifId = EXPORT_NOTIF_ID_BASE + (track.id.hashCode() and 0xFF)
            nm.notify(notifId, notif)
        }
    }

    private fun safeFreeBytes(dir: File): Long {
        return runCatching {
            if (!dir.exists()) dir.mkdirs()
            StatFs(dir.absolutePath).availableBytes.coerceAtLeast(0L)
        }.getOrDefault(0L)
    }

    companion object {
        private const val TAG = "SameBeatDownload"
        private const val DOWNLOADS_DIR_NAME = "downloads"
        const val CHANNEL_DOWNLOADS = "samebeat_downloads_channel"
        private const val EXPORT_NOTIF_ID_BASE = 7800
    }
}

/**
 * Pure filename sanitization and MIME resolution helper for "Save to device" (SAF) exports.
 */
object DeviceExportHelper {
    private val ILLEGAL_CHARS_REGEX = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+")
    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private const val MAX_BASE_LENGTH = 100

    data class ExportSpec(
        val suggestedFilename: String,
        val mimeType: String
    )

    fun formatSavedTrackLabel(track: Track): String {
        val cleanTitle = track.title.trim().ifBlank { "Track" }
        val displayArtist = Track.sanitizeArtistDisplay(track.artist)
        return if (displayArtist.equals("Unknown Artist", ignoreCase = true) || displayArtist.isBlank()) {
            cleanTitle
        } else {
            "$displayArtist - $cleanTitle"
        }
    }

    fun formatSavedSnackbarMessage(track: Track): String =
        "Saved \"${formatSavedTrackLabel(track)}\" to device"

    fun mimeTypeForExtension(extension: String): String {
        return when (extension.trim().lowercase(Locale.ROOT).removePrefix(".")) {
            "webm", "opus" -> "audio/webm"
            "mp3" -> "audio/mpeg"
            "ogg" -> "audio/ogg"
            else -> "audio/mp4"
        }
    }

    fun sanitizeSegment(raw: String): String {
        val cleaned = raw
            .replace(ILLEGAL_CHARS_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
            .trim('.')
            .trim()
        return cleaned
    }

    fun sanitizeFilename(
        artist: String,
        title: String,
        extension: String = "m4a"
    ): String {
        val safeExt = extension.trim().lowercase(Locale.ROOT).removePrefix(".")
            .takeIf { it.matches(Regex("[a-z0-9]{2,5}")) } ?: "m4a"
        val cleanTitle = sanitizeSegment(title).ifBlank { "SameBeat Track" }
        val displayArtist = Track.sanitizeArtistDisplay(artist)
        val cleanArtist = if (displayArtist.equals("Unknown Artist", ignoreCase = true)) {
            ""
        } else {
            sanitizeSegment(displayArtist)
        }
        val rawBase = if (cleanArtist.isNotBlank()) "$cleanArtist - $cleanTitle" else cleanTitle
        val base = rawBase.take(MAX_BASE_LENGTH).trim().trimEnd('.', '-', ' ').ifBlank { "SameBeat Track" }
        return "$base.$safeExt"
    }

    fun buildExportSpec(
        track: Track,
        existingRecord: DownloadedTrackEntity?,
        fileReadable: Boolean
    ): ExportSpec {
        val ext = if (DownloadStorageHelper.shouldSkipCompletedDownload(existingRecord, fileReadable)) {
            DownloadStorageHelper.extensionForMime(existingRecord?.mimeType)
        } else {
            "m4a"
        }
        return ExportSpec(
            suggestedFilename = sanitizeFilename(track.artist, track.title, ext),
            mimeType = mimeTypeForExtension(ext)
        )
    }
}
