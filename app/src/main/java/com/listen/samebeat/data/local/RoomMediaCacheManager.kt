package com.listen.samebeat.data.local

import android.content.Context
import java.io.File

/**
 * Manages ephemeral decrypted WebP images strictly inside private app cache
 * (`cacheDir/room_media/{roomCode}/{msgId}.webp`). Never writes to MediaStore or public Gallery.
 */
class RoomMediaCacheManager(private val cacheDir: File) {

    constructor(context: Context) : this(context.applicationContext.cacheDir)

    private val rootDir: File
        get() = File(cacheDir, ROOM_MEDIA_DIR_NAME)

    fun saveWebp(roomCode: String, msgId: String, bytes: ByteArray): File {
        val safeRoom = sanitizeSegment(roomCode).uppercase()
        val safeMsg = sanitizeSegment(msgId)
        val roomDir = File(rootDir, safeRoom)
        if (!roomDir.exists()) {
            roomDir.mkdirs()
        }
        val target = File(roomDir, "$safeMsg.webp")
        val tmp = File(roomDir, "$safeMsg.webp.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
        return target
    }

    fun deleteMessageMedia(localPath: String) {
        if (localPath.isBlank()) return
        runCatching {
            val file = File(localPath).canonicalFile
            val rootCanonical = rootDir.canonicalFile
            if (file.path.startsWith(rootCanonical.path + File.separator) && file.exists()) {
                file.delete()
            }
        }
    }

    fun wipeRoomMedia(roomCode: String) {
        val safeRoom = sanitizeSegment(roomCode).uppercase()
        if (safeRoom.isBlank()) return
        runCatching {
            val roomDir = File(rootDir, safeRoom)
            if (roomDir.exists()) {
                roomDir.deleteRecursively()
            }
        }
    }

    fun listCachedRoomCodes(): Set<String> {
        return runCatching {
            if (!rootDir.exists() || !rootDir.isDirectory) return@runCatching emptySet()
            rootDir.listFiles()
                ?.filter { it.isDirectory }
                ?.map { it.name.trim().uppercase() }
                ?.filter { it.isNotBlank() }
                ?.toSet()
                .orEmpty()
        }.getOrDefault(emptySet())
    }

    fun pruneInvalidDirectories() {
        runCatching {
            if (!rootDir.exists() || !rootDir.isDirectory) return@runCatching
            rootDir.listFiles()?.forEach { entry ->
                if (!entry.isDirectory || !ROOM_CODE_REGEX.matches(entry.name.trim().uppercase())) {
                    entry.deleteRecursively()
                }
            }
        }
    }

    private fun sanitizeSegment(raw: String): String =
        raw.trim().replace(Regex("[^A-Za-z0-9_-]"), "_").take(80).ifBlank { "item" }

    companion object {
        const val ROOM_MEDIA_DIR_NAME = "room_media"
        private val ROOM_CODE_REGEX = Regex("^SB-[A-Z0-9]{5}$")
    }
}
