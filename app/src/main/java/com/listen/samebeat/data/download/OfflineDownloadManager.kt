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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeCalls = ConcurrentHashMap<String, Call>()
    private val activeTempFiles = ConcurrentHashMap<String, File>()
    private val cancelledIds = ConcurrentHashMap.newKeySet<String>()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    val downloadsFlow: Flow<List<DownloadedTrackEntity>> = downloadedTrackDao.observeAll()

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

    fun downloadTrack(track: Track, allowInternalFallback: Boolean = false) {
        if (track.id.isBlank()) return
        if (activeJobs[track.id]?.isActive == true) return

        val storageResult = resolveTargetStorage(allowInternalFallback = allowInternalFallback)
        val chosenVolume = (storageResult as? StorageResolutionResult.Ready)?.volume ?: return

        cancelledIds.remove(track.id)

        val job = scope.launch {
            val existing = downloadedTrackDao.getByVideoId(track.id)
            val existingReadable = existing?.localPath?.let(::isLocalFileReadable) == true
            if (DownloadStorageHelper.shouldSkipCompletedDownload(existing, existingReadable)) {
                // Already downloaded and readable offline — never overwrite or re-download.
                return@launch
            }

            val rootPath = chosenVolume.rootPath ?: context.filesDir.absolutePath
            val downloadsDir = File(rootPath, DOWNLOADS_DIR_NAME).apply { mkdirs() }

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
                    downloadedAt = System.currentTimeMillis()
                )
            )

            var tempFile: File? = null
            var activeCall: Call? = null
            try {
                ensureActive()
                if (cancelledIds.contains(track.id)) {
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
                if (cancelledIds.contains(track.id)) {
                    throw CancellationException("Download cancelled after resolve")
                }

                val ext = DownloadStorageHelper.extensionForMime(resolved.mimeType)
                val finalFile = File(downloadsDir, "${track.id}.$ext")
                tempFile = File(downloadsDir, "${track.id}.$ext.tmp")
                if (tempFile.exists()) tempFile.delete()
                activeTempFiles[track.id] = tempFile

                val reqBuilder = Request.Builder()
                    .url(resolved.audioUri.toString())
                    .header("User-Agent", resolved.userAgent)
                resolved.headers.forEach { (k, v) ->
                    if (!k.equals("User-Agent", ignoreCase = true)) {
                        reqBuilder.header(k, v)
                    }
                }

                val call = httpClient.newCall(reqBuilder.build())
                activeCall = call
                activeCalls[track.id] = call

                if (!isActive || cancelledIds.contains(track.id)) {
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
                                if (!isActive || cancelledIds.contains(track.id)) {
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
                                    downloadedTrackDao.updateProgress(track.id, pct, downloadedBytes)
                                }
                            }
                            output.flush()
                        }
                    }

                    if (!isActive || cancelledIds.contains(track.id)) {
                        throw CancellationException("Download cancelled before commit")
                    }
                    if (downloadedBytes <= 0L) {
                        throw IllegalStateException("Downloaded 0 bytes")
                    }

                    // Atomically swap tempFile -> finalFile only after full download succeeded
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
                            downloadedAt = System.currentTimeMillis()
                        )
                    )
                }
            } catch (ce: CancellationException) {
                runCatching { tempFile?.delete() }
                cleanupOrphanTempFiles(track.id)
                downloadedTrackDao.deleteByVideoId(track.id)
                throw ce
            } catch (_: Exception) {
                runCatching { tempFile?.delete() }
                if (cancelledIds.contains(track.id) || !coroutineContext.isActive) {
                    // OkHttp Call.cancel() surfaces as IOException("Canceled") — clean up completely
                    cleanupOrphanTempFiles(track.id)
                    downloadedTrackDao.deleteByVideoId(track.id)
                } else {
                    downloadedTrackDao.updateStatus(track.id, DownloadStatus.FAILED, 0)
                }
            } finally {
                if (activeCall != null) {
                    activeCalls.remove(track.id, activeCall)
                } else {
                    activeCalls.remove(track.id)
                }
                activeTempFiles.remove(track.id)
                activeJobs.remove(track.id)
                cancelledIds.remove(track.id)
            }
        }
        activeJobs[track.id] = job
    }

    /**
     * Queues downloads only for tracks that do not already have a COMPLETED readable file.
     * Returns the number of tracks actually scheduled (excluding already-downloaded tracks).
     */
    suspend fun downloadTracksSkippingCompleted(
        tracks: List<Track>,
        allowInternalFallback: Boolean = false
    ): Int = withContext(Dispatchers.IO) {
        val existingById = downloadedTrackDao.getAll().associateBy { it.videoId }
        val missing = DownloadStorageHelper.filterTracksNeedingDownload(
            tracks = tracks,
            existingById = existingById,
            isFileReadable = ::isLocalFileReadable
        )
        missing.forEach { track ->
            downloadTrack(track, allowInternalFallback = allowInternalFallback)
        }
        missing.size
    }

    fun retryDownload(record: DownloadedTrackEntity, allowInternalFallback: Boolean = false) {
        downloadTrack(record.toTrack(), allowInternalFallback = allowInternalFallback)
    }

    fun cancelDownload(videoId: String) {
        cancelledIds.add(videoId)
        activeCalls.remove(videoId)?.cancel()
        activeJobs.remove(videoId)?.cancel()
        activeTempFiles.remove(videoId)?.let { f -> runCatching { f.delete() } }
        scope.launch {
            cleanupOrphanTempFiles(videoId)
            val existing = downloadedTrackDao.getByVideoId(videoId)
            val existingReadable = existing?.localPath?.let(::isLocalFileReadable) == true
            if (!DownloadStorageHelper.shouldSkipCompletedDownload(existing, existingReadable)) {
                downloadedTrackDao.deleteByVideoId(videoId)
            }
        }
    }

    fun deleteDownload(videoId: String) {
        cancelledIds.add(videoId)
        activeCalls.remove(videoId)?.cancel()
        activeJobs.remove(videoId)?.cancel()
        activeTempFiles.remove(videoId)?.let { f -> runCatching { f.delete() } }
        scope.launch {
            val existing = downloadedTrackDao.getByVideoId(videoId)
            existing?.localPath?.takeIf { it.isNotBlank() }?.let { path ->
                runCatching { File(path).delete() }
            }
            cleanupOrphanTempFiles(videoId)
            downloadedTrackDao.deleteByVideoId(videoId)
        }
    }

    fun clearAllDownloads() {
        activeJobs.keys.forEach { cancelledIds.add(it) }
        activeCalls.values.forEach { it.cancel() }
        activeCalls.clear()
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
        activeTempFiles.values.forEach { f -> runCatching { f.delete() } }
        activeTempFiles.clear()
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
