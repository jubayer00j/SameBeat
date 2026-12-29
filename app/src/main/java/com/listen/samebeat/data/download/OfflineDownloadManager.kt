package com.listen.samebeat.data.download

import android.content.Context
import android.os.Environment
import android.os.StatFs
import androidx.core.content.ContextCompat
import com.listen.samebeat.data.local.DownloadedTrackDao
import com.listen.samebeat.data.local.DownloadedTrackEntity
import com.listen.samebeat.data.local.PreferencesRepository
import com.listen.samebeat.data.local.toTrack
import com.listen.samebeat.data.model.DownloadStorageType
import com.listen.samebeat.data.model.Track
import com.listen.samebeat.data.stream.StreamExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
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
        @Volatile var call: Call? = null,
        @Volatile var tempFile: File? = null,
        @Volatile var cancelled: Boolean = false,
        @Volatile var promotedToManual: Boolean = false
    )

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

            var tempFile: File? = null
            try {
                ensureActive()
                if (handle.cancelled || !tokenGuard.isCurrent(track.id, myToken)) {
                    throw CancellationException("Download cancelled before resolve")
                }

                val dataSaver = preferencesRepository.preferences.value.dataSaver
                val resolved = streamExtractor.resolve(
                    track = track,
                    dataSaver = dataSaver,
                    excludedClients = emptySet(),
                    bypassCache = false
                ).getOrThrow()

                ensureActive()
                if (handle.cancelled || !tokenGuard.isCurrent(track.id, myToken)) {
                    throw CancellationException("Download cancelled after resolve")
                }

                val ext = DownloadStorageHelper.extensionForMime(resolved.mimeType)
                val finalFile = File(downloadsDir, "${track.id}.$ext")
                // Token-scoped temp filename ensures an old job can never delete a newer job's temp file
                tempFile = File(downloadsDir, "${track.id}.$ext.$myToken.tmp")
                if (tempFile.exists()) tempFile.delete()
                handle.tempFile = tempFile

                val reqBuilder = Request.Builder()
                    .url(resolved.audioUri.toString())
                    .header("User-Agent", resolved.userAgent)
                resolved.headers.forEach { (k, v) ->
                    if (!k.equals("User-Agent", ignoreCase = true)) {
                        reqBuilder.header(k, v)
                    }
                }

                val call = httpClient.newCall(reqBuilder.build())
                handle.call = call

                if (!isActive || handle.cancelled || !tokenGuard.isCurrent(track.id, myToken)) {
                    call.cancel()
                    throw CancellationException("Download cancelled before HTTP execute")
                }

                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("Download HTTP ${response.code}")
                    }
                    val body = response.body ?: throw IllegalStateException("Empty download body")
                    val totalBytes = body.contentLength()
                    var downloadedBytes = 0L
                    var lastReportedProgress = -1

                    body.byteStream().use { input ->
                        FileOutputStream(tempFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                if (!isActive || handle.cancelled || !tokenGuard.isCurrent(track.id, myToken)) {
                                    call.cancel()
                                    throw CancellationException("Download cancelled mid-stream")
                                }
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                downloadedBytes += read
                                val pct = if (totalBytes > 0L) {
                                    ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 99)
                                } else {
                                    0
                                }
                                if (pct != lastReportedProgress && (pct - lastReportedProgress >= 4 || lastReportedProgress < 0)) {
                                    lastReportedProgress = pct
                                    if (tokenGuard.isCurrent(track.id, myToken) && !handle.cancelled) {
                                        downloadedTrackDao.updateProgress(track.id, pct, downloadedBytes)
                                    }
                                }
                            }
                            output.flush()
                        }
                    }

                    if (!isActive || handle.cancelled || !tokenGuard.isCurrent(track.id, myToken)) {
                        throw CancellationException("Download cancelled before commit")
                    }
                    if (downloadedBytes <= 0L) {
                        throw IllegalStateException("Downloaded 0 bytes")
                    }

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
                                durationMs = resolved.durationMs.takeIf { it > 0L } ?: track.durationMs,
                                artworkUrl = track.thumbUrl,
                                storageType = chosenVolume.type.name,
                                localPath = finalFile.absolutePath,
                                mimeType = resolved.mimeType.ifBlank { "audio/mp4" },
                                sizeBytes = finalFile.length(),
                                status = DownloadStatus.COMPLETED,
                                progress = 100,
                                downloadedAt = System.currentTimeMillis(),
                                isAutoDownload = effectiveIsAuto && !handle.promotedToManual
                            )
                        )
                    }
                }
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
            } catch (_: Exception) {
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
            handle.cancelled = true
            handle.call?.cancel()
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
            handle.cancelled = true
            handle.call?.cancel()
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
            handle.cancelled = true
            handle.call?.cancel()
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
        DeviceExportHelper.buildExportSpec(track, existing, readable)
    }

    /**
     * Exports [track] to a user-picked SAF [destinationUri].
     * - If an offline downloaded file already exists and is readable, copies it directly (zero extra data).
     * - Otherwise stream-downloads directly to [destinationUri].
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

            val outputStream = context.contentResolver.openOutputStream(destinationUri, "w")
                ?: throw IllegalStateException("Couldn't open destination file")

            outputStream.use { out ->
                if (localFile != null) {
                    var copied = 0L
                    localFile.inputStream().use { input ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            copied += read
                        }
                    }
                    out.flush()
                    if (copied <= 0L) throw IllegalStateException("Source offline file is empty")
                    copied
                } else {
                    val dataSaver = preferencesRepository.preferences.value.dataSaver
                    val resolved = streamExtractor.resolve(
                        track = track,
                        dataSaver = dataSaver,
                        excludedClients = emptySet(),
                        bypassCache = false
                    ).getOrThrow()

                    val reqBuilder = Request.Builder()
                        .url(resolved.audioUri.toString())
                        .header("User-Agent", resolved.userAgent)
                    resolved.headers.forEach { (k, v) ->
                        if (!k.equals("User-Agent", ignoreCase = true)) {
                            reqBuilder.header(k, v)
                        }
                    }

                    httpClient.newCall(reqBuilder.build()).execute().use { response ->
                        if (!response.isSuccessful) {
                            throw IllegalStateException("Export HTTP ${response.code}")
                        }
                        val body = response.body ?: throw IllegalStateException("Empty audio stream")
                        var written = 0L
                        body.byteStream().use { input ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                ensureActive()
                                val read = input.read(buffer)
                                if (read <= 0) break
                                out.write(buffer, 0, read)
                                written += read
                            }
                        }
                        out.flush()
                        if (written <= 0L) throw IllegalStateException("Downloaded stream was empty")
                        written
                    }
                }
            }
        }
    }

    private fun safeFreeBytes(dir: File): Long {
        return runCatching {
            if (!dir.exists()) dir.mkdirs()
            StatFs(dir.absolutePath).availableBytes.coerceAtLeast(0L)
        }.getOrDefault(0L)
    }

    companion object {
        private const val DOWNLOADS_DIR_NAME = "downloads"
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
