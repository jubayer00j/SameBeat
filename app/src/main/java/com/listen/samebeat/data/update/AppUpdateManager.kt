package com.listen.samebeat.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.annotation.Keep
import androidx.core.content.FileProvider
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ValueEventListener
import com.listen.samebeat.BuildConfig
import com.listen.samebeat.data.remote.FirebaseManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

@Keep
data class ReleaseConfig(
    val minSupportedVersionCode: Long = 0L,
    val latestVersionCode: Long = 0L,
    val latestVersionName: String = "",
    val apkUrl: String = "",
    val releaseNotes: String = "",
    val sha256: String = ""
) {
    fun parsedHighlights(): List<String> = AppUpdateManager.parseReleaseNotes(releaseNotes)

    fun isMandatoryFor(currentVersionCode: Int): Boolean =
        AppUpdateManager.shouldForceUpdate(currentVersionCode, this)
}

sealed class UpdateDownloadState {
    data object Idle : UpdateDownloadState()
    data class Downloading(
        val progressPercent: Int,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : UpdateDownloadState()
    data object Verifying : UpdateDownloadState()
    data class NeedsInstallPermission(val apkFilePath: String) : UpdateDownloadState()
    data class ReadyToInstall(val apkFilePath: String) : UpdateDownloadState()
    data class Error(val message: String) : UpdateDownloadState()
}

/**
 * Mandatory in-app force-update manager backed by Firebase Realtime Database (`/appConfig/latestRelease`).
 *
 * - Uses a real-time `ValueEventListener` so updates trigger immediately on launch and even while open.
 * - Fails safely when offline or Firebase is unreachable (never locks out users without a valid config).
 * - Downloads APK via OkHttp into `cacheDir/updates/SameBeat-update.apk`, verifies optional SHA-256,
 *   handles Android 8.1+ "Install unknown apps" permission cleanly, and launches the package installer
 *   via `FileProvider`.
 */
class AppUpdateManager(
    private val context: Context,
    private val firebaseManager: FirebaseManager
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val _mandatoryRelease = MutableStateFlow<ReleaseConfig?>(null)
    val mandatoryRelease: StateFlow<ReleaseConfig?> = _mandatoryRelease.asStateFlow()

    private val _downloadState = MutableStateFlow<UpdateDownloadState>(UpdateDownloadState.Idle)
    val downloadState: StateFlow<UpdateDownloadState> = _downloadState.asStateFlow()

    private var downloadJob: Job? = null

    init {
        cleanupCachedUpdates()
        attachReleaseConfigListener()
    }

    private fun updatesDir(): File = File(appContext.cacheDir, UPDATES_DIR_NAME)

    fun cleanupCachedUpdates() {
        scope.launch {
            runCatching {
                val dir = updatesDir()
                if (dir.exists() && dir.isDirectory) {
                    dir.listFiles()?.forEach { file ->
                        if (file.isFile && file.name.endsWith(".apk", ignoreCase = true)) {
                            file.delete()
                        }
                    }
                }
            }
        }
    }

    private fun attachReleaseConfigListener() {
        val db = firebaseManager.database ?: return
        runCatching {
            val ref = db.getReference("appConfig").child("latestRelease")
            ref.addValueEventListener(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    if (!snapshot.exists()) {
                        _mandatoryRelease.value = null
                        return
                    }
                    val config = parseSnapshot(snapshot)
                    if (config.isMandatoryFor(BuildConfig.VERSION_CODE)) {
                        _mandatoryRelease.value = config
                    } else {
                        _mandatoryRelease.value = null
                    }
                }

                override fun onCancelled(error: DatabaseError) {
                    // Fail safely when offline or rules block access — never lock out users
                    Log.w(TAG, "Release config check cancelled: ${error.message}")
                }
            })
        }.onFailure { err ->
            Log.w(TAG, "Unable to attach release config listener: ${err.message}")
        }
    }

    private fun parseSnapshot(snapshot: DataSnapshot): ReleaseConfig {
        val direct = runCatching { snapshot.getValue(ReleaseConfig::class.java) }.getOrNull()
        if (direct != null && direct.apkUrl.isNotBlank()) {
            return direct
        }
        return ReleaseConfig(
            minSupportedVersionCode = snapshot.child("minSupportedVersionCode").safeLong(),
            latestVersionCode = snapshot.child("latestVersionCode").safeLong(),
            latestVersionName = snapshot.child("latestVersionName").safeString(),
            apkUrl = snapshot.child("apkUrl").safeString(),
            releaseNotes = snapshot.child("releaseNotes").safeString(),
            sha256 = snapshot.child("sha256").safeString()
        )
    }

    fun startUpdateDownload(config: ReleaseConfig? = _mandatoryRelease.value) {
        val targetConfig = config ?: return
        if (!isValidHttpsUrl(targetConfig.apkUrl)) {
            _downloadState.value = UpdateDownloadState.Error("Invalid update download URL.")
            return
        }
        downloadJob?.cancel()
        downloadJob = scope.launch {
            _downloadState.value = UpdateDownloadState.Downloading(
                progressPercent = 0,
                downloadedBytes = 0L,
                totalBytes = -1L
            )
            try {
                val dir = updatesDir()
                if (!dir.exists()) dir.mkdirs()
                // Delete any previous partial or old APK files before downloading
                dir.listFiles()?.forEach { if (it.isFile) it.delete() }

                val targetFile = File(dir, UPDATE_APK_FILENAME)
                val request = Request.Builder()
                    .url(targetConfig.apkUrl.trim())
                    .get()
                    .header("Accept", "application/vnd.android.package-archive, application/octet-stream, */*")
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("Download failed (HTTP ${response.code})")
                    }
                    val body = response.body ?: throw IllegalStateException("Empty download response")
                    val totalBytes = body.contentLength()
                    var downloadedBytes = 0L
                    var lastEmitMs = 0L
                    val buffer = ByteArray(16 * 1024)

                    body.byteStream().use { input ->
                        FileOutputStream(targetFile).use { output ->
                            while (isActive) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                downloadedBytes += read

                                val now = System.currentTimeMillis()
                                if (now - lastEmitMs >= 75L || (totalBytes > 0L && downloadedBytes >= totalBytes)) {
                                    lastEmitMs = now
                                    val percent = if (totalBytes > 0L) {
                                        ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                    } else {
                                        -1
                                    }
                                    _downloadState.value = UpdateDownloadState.Downloading(
                                        progressPercent = percent,
                                        downloadedBytes = downloadedBytes,
                                        totalBytes = totalBytes
                                    )
                                }
                            }
                            output.flush()
                        }
                    }
                }

                if (!isActive) return@launch

                // Optional SHA-256 verification
                val expectedSha = targetConfig.sha256.trim()
                if (expectedSha.isNotEmpty()) {
                    _downloadState.value = UpdateDownloadState.Verifying
                    val actualSha = computeSha256Hex(targetFile)
                    if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                        runCatching { targetFile.delete() }
                        _downloadState.value = UpdateDownloadState.Error(
                            "Downloaded APK failed SHA-256 verification. Please retry."
                        )
                        return@launch
                    }
                }

                if (!canRequestPackageInstalls()) {
                    _downloadState.value = UpdateDownloadState.NeedsInstallPermission(targetFile.absolutePath)
                } else {
                    launchApkInstaller(targetFile)
                }
            } catch (e: Exception) {
                if (isActive) {
                    Log.w(TAG, "APK update download failed: ${e.message}", e)
                    _downloadState.value = UpdateDownloadState.Error(
                        e.localizedMessage ?: "Download failed. Check your connection and retry."
                    )
                }
            }
        }
    }

    fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { appContext.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        } else {
            true
        }
    }

    fun openInstallUnknownAppsSettings(activityContext: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appContext.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { activityContext.startActivity(intent) }
        }
    }

    /**
     * Called when the user returns to SameBeat from Android's "Install unknown apps" settings screen.
     * Auto-resumes launching the installer if permission was granted and the APK is ready.
     */
    fun resumeInstallIfPermitted() {
        val current = _downloadState.value
        val path = when (current) {
            is UpdateDownloadState.NeedsInstallPermission -> current.apkFilePath
            is UpdateDownloadState.ReadyToInstall -> current.apkFilePath
            else -> return
        }
        val file = File(path)
        if (!file.exists()) {
            _downloadState.value = UpdateDownloadState.Idle
            return
        }
        if (current is UpdateDownloadState.NeedsInstallPermission && canRequestPackageInstalls()) {
            launchApkInstaller(file)
        }
    }

    fun relaunchInstallerIfReady() {
        val current = _downloadState.value
        val path = when (current) {
            is UpdateDownloadState.ReadyToInstall -> current.apkFilePath
            is UpdateDownloadState.NeedsInstallPermission -> current.apkFilePath
            else -> null
        } ?: return
        val file = File(path)
        if (!file.exists()) {
            startUpdateDownload()
            return
        }
        if (!canRequestPackageInstalls()) {
            _downloadState.value = UpdateDownloadState.NeedsInstallPermission(file.absolutePath)
        } else {
            launchApkInstaller(file)
        }
    }

    private fun launchApkInstaller(apkFile: File) {
        try {
            val contentUri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            _downloadState.value = UpdateDownloadState.ReadyToInstall(apkFile.absolutePath)
            appContext.startActivity(installIntent)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to launch package installer: ${e.message}", e)
            _downloadState.value = UpdateDownloadState.Error(
                e.localizedMessage ?: "Couldn't open Android installer. Tap Retry."
            )
        }
    }

    private fun DataSnapshot.safeLong(): Long {
        val v = value ?: return 0L
        return when (v) {
            is Number -> v.toLong()
            is String -> v.toLongOrNull() ?: 0L
            else -> 0L
        }
    }

    private fun DataSnapshot.safeString(): String = value?.toString()?.trim().orEmpty()

    companion object {
        private const val TAG = "SameBeatUpdate"
        const val UPDATES_DIR_NAME = "updates"
        const val UPDATE_APK_FILENAME = "SameBeat-update.apk"

        fun isValidHttpsUrl(url: String): Boolean {
            val trimmed = url.trim()
            if (!trimmed.startsWith("https://", ignoreCase = true)) return false
            val hostPart = trimmed.removePrefix("https://").removePrefix("HTTPS://").substringBefore("/")
            return hostPart.isNotBlank() && hostPart.contains(".")
        }

        fun shouldForceUpdate(currentVersionCode: Int, config: ReleaseConfig): Boolean {
            if (config.minSupportedVersionCode <= 0L) return false
            if (!isValidHttpsUrl(config.apkUrl)) return false
            return currentVersionCode.toLong() < config.minSupportedVersionCode
        }

        fun parseReleaseNotes(raw: String): List<String> {
            return raw.lines()
                .map { it.trim().trimStart('-', '•', '*', ' ').trim() }
                .filter { it.isNotEmpty() }
        }

        fun formatBytesMb(bytes: Long): String {
            if (bytes <= 0L) return "0.0 MB"
            val mb = bytes.toDouble() / (1024.0 * 1024.0)
            return String.format(Locale.US, "%.1f MB", mb)
        }

        fun computeSha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { fis ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = fis.read(buf)
                    if (read == -1) break
                    digest.update(buf, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
