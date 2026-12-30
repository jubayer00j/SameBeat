package com.listen.samebeat.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.listen.samebeat.data.model.RecentRoomItem
import com.listen.samebeat.data.model.Track
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "liked_songs")
data class LikedSongEntity(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String,
    val thumbUrl: String,
    val durationMs: Long,
    val cachedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "listen_again")
data class ListenAgainEntity(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String,
    val thumbUrl: String,
    val durationMs: Long,
    val playedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "recent_emojis")
data class RecentEmojiEntity(
    @PrimaryKey val emoji: String,
    val lastUsedMs: Long = System.currentTimeMillis(),
    val usageCount: Int = 1
)

@Entity(tableName = "recent_rooms")
data class RecentRoomEntity(
    @PrimaryKey val code: String,
    val title: String,
    val coverUrl: String,
    val memberCount: Int,
    val memberAvatarsCsv: String,
    val lastActiveMs: Long
)

@Entity(tableName = "cached_lyrics")
data class CachedLyricsEntity(
    @PrimaryKey val videoId: String,
    val sourceLabel: String,
    val syncedLrc: String,
    val plainLyrics: String,
    val preferredProvider: String = "AUTO",
    val syncOffsetMs: Long = 0L,
    val cachedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "search_history")
data class SearchHistoryEntity(
    @PrimaryKey val normalizedKey: String,
    val query: String,
    val searchedAtMs: Long = System.currentTimeMillis()
)

object SearchHistoryPolicy {
    const val MAX_ENTRIES = 15

    fun normalizeKey(raw: String): String =
        raw.trim().replace(Regex("\\s+"), " ").lowercase(java.util.Locale.ROOT)

    fun cleanQuery(raw: String): String =
        raw.trim().replace(Regex("\\s+"), " ")

    fun recordQuery(
        existing: List<String>,
        rawQuery: String,
        maxEntries: Int = MAX_ENTRIES
    ): List<String> {
        val cleaned = cleanQuery(rawQuery)
        if (cleaned.isBlank()) return existing
        val key = normalizeKey(cleaned)
        val filtered = existing.filterNot { normalizeKey(it) == key }
        return (listOf(cleaned) + filtered).take(maxEntries.coerceAtLeast(1))
    }

    fun removeQuery(existing: List<String>, targetQuery: String): List<String> {
        val key = normalizeKey(targetQuery)
        if (key.isBlank()) return existing
        return existing.filterNot { normalizeKey(it) == key }
    }
}

fun LikedSongEntity.toTrack(): Track = Track(
    id = id,
    title = title,
    artist = artist,
    thumbUrl = thumbUrl,
    durationMs = durationMs
)

fun ListenAgainEntity.toTrack(): Track = Track(
    id = id,
    title = title,
    artist = artist,
    thumbUrl = thumbUrl,
    durationMs = durationMs
)

fun RecentRoomEntity.toRecentRoomItem(): RecentRoomItem = RecentRoomItem(
    code = code,
    title = title,
    coverUrl = coverUrl,
    memberCount = memberCount,
    memberAvatars = memberAvatarsCsv.split("|").filter { it.isNotBlank() },
    lastActiveMs = lastActiveMs
)

@Dao
interface LikedSongDao {
    @Query("SELECT * FROM liked_songs ORDER BY cachedAtMs DESC")
    fun observeAll(): Flow<List<LikedSongEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<LikedSongEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: LikedSongEntity)

    @Query("DELETE FROM liked_songs WHERE id = :videoId")
    suspend fun deleteById(videoId: String)

    @Query("DELETE FROM liked_songs")
    suspend fun clearAll()
}

@Dao
interface ListenAgainDao {
    @Query("SELECT * FROM listen_again ORDER BY playedAtMs DESC LIMIT 18")
    fun observeAll(): Flow<List<ListenAgainEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<ListenAgainEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: ListenAgainEntity)

    @Query("DELETE FROM listen_again")
    suspend fun clearAll()
}

@Dao
interface RecentEmojiDao {
    @Query("SELECT * FROM recent_emojis ORDER BY lastUsedMs DESC LIMIT 24")
    fun observeRecent(): Flow<List<RecentEmojiEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: RecentEmojiEntity)
}

@Dao
interface RecentRoomDao {
    @Query("SELECT * FROM recent_rooms ORDER BY lastActiveMs DESC LIMIT 10")
    fun observeRecent(): Flow<List<RecentRoomEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: RecentRoomEntity)

    @Query("DELETE FROM recent_rooms WHERE code = :code")
    suspend fun deleteByCode(code: String)
}

@Dao
interface LyricsDao {
    @Query("SELECT * FROM cached_lyrics WHERE videoId = :videoId LIMIT 1")
    suspend fun getByVideoId(videoId: String): CachedLyricsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: CachedLyricsEntity)

    @Query("UPDATE cached_lyrics SET syncOffsetMs = :offsetMs WHERE videoId = :videoId")
    suspend fun updateSyncOffset(videoId: String, offsetMs: Long)

    @Query("UPDATE cached_lyrics SET preferredProvider = :provider WHERE videoId = :videoId")
    suspend fun updatePreferredProvider(videoId: String, provider: String)

    @Query("DELETE FROM cached_lyrics WHERE videoId = :videoId")
    suspend fun deleteByVideoId(videoId: String)
}

@Dao
interface SearchHistoryDao {
    @Query("SELECT * FROM search_history ORDER BY searchedAtMs DESC LIMIT 15")
    fun observeRecent(): Flow<List<SearchHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SearchHistoryEntity)

    @Query("DELETE FROM search_history WHERE normalizedKey = :normalizedKey")
    suspend fun deleteByKey(normalizedKey: String)

    @Query("DELETE FROM search_history")
    suspend fun clearAll()

    @Query(
        """
        DELETE FROM search_history
        WHERE normalizedKey NOT IN (
            SELECT normalizedKey FROM search_history ORDER BY searchedAtMs DESC LIMIT :limit
        )
        """
    )
    suspend fun trimToLimit(limit: Int = SearchHistoryPolicy.MAX_ENTRIES)
}

@Entity(tableName = "local_playlists")
data class LocalPlaylistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "local_playlist_tracks",
    indices = [androidx.room.Index(value = ["playlistId"])]
)
data class LocalPlaylistTrackEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0L,
    val playlistId: String,
    val videoId: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val artworkUrl: String,
    val position: Int,
    val addedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "recently_played")
data class RecentlyPlayedEntity(
    @PrimaryKey val videoId: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val artworkUrl: String,
    val playedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "downloaded_tracks")
data class DownloadedTrackEntity(
    @PrimaryKey val videoId: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val artworkUrl: String,
    val storageType: String, // "INTERNAL" | "SD_CARD"
    val localPath: String,
    val mimeType: String,
    val sizeBytes: Long,
    val status: String, // "DOWNLOADING" | "COMPLETED" | "FAILED"
    val progress: Int, // 0..100
    val downloadedAt: Long = System.currentTimeMillis(),
    val isAutoDownload: Boolean = false
)

fun LocalPlaylistTrackEntity.toTrack(): Track = Track(
    id = videoId,
    title = title,
    artist = artist,
    thumbUrl = artworkUrl,
    durationMs = durationMs
)

fun RecentlyPlayedEntity.toTrack(): Track = Track(
    id = videoId,
    title = title,
    artist = Track.sanitizeArtistDisplay(artist),
    thumbUrl = artworkUrl,
    durationMs = durationMs
)

fun DownloadedTrackEntity.toTrack(): Track = Track(
    id = videoId,
    title = title,
    artist = Track.sanitizeArtistDisplay(artist),
    thumbUrl = artworkUrl,
    durationMs = durationMs
)

object LocalPlaylistPolicy {
    fun reorderTracks(
        tracks: List<LocalPlaylistTrackEntity>,
        fromIndex: Int,
        toIndex: Int
    ): List<LocalPlaylistTrackEntity> {
        if (fromIndex !in tracks.indices || toIndex !in tracks.indices || fromIndex == toIndex) {
            return tracks
        }
        val mutable = tracks.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        return mutable.mapIndexed { idx, item -> item.copy(position = idx) }
    }

    fun removeTrackByRowId(
        tracks: List<LocalPlaylistTrackEntity>,
        rowId: Long
    ): List<LocalPlaylistTrackEntity> {
        return tracks
            .filterNot { it.rowId == rowId }
            .mapIndexed { idx, item -> item.copy(position = idx) }
    }
}

object RecentlyPlayedPolicy {
    const val MAX_ENTRIES = 50

    fun recordPlayed(
        existing: List<Track>,
        track: Track,
        maxEntries: Int = MAX_ENTRIES
    ): List<Track> {
        if (track.id.isBlank()) return existing
        val filtered = existing.filterNot { it.id == track.id }
        return (listOf(track) + filtered).take(maxEntries.coerceAtLeast(1))
    }
}

@Dao
interface LocalPlaylistDao {
    @Query("SELECT * FROM local_playlists ORDER BY updatedAt DESC")
    fun observePlaylists(): Flow<List<LocalPlaylistEntity>>

    @Query("SELECT * FROM local_playlist_tracks ORDER BY playlistId ASC, position ASC, rowId ASC")
    fun observeAllTracks(): Flow<List<LocalPlaylistTrackEntity>>

    @Query("SELECT * FROM local_playlist_tracks WHERE playlistId = :playlistId ORDER BY position ASC, rowId ASC")
    fun observeTracksForPlaylist(playlistId: String): Flow<List<LocalPlaylistTrackEntity>>

    @Query("SELECT * FROM local_playlist_tracks WHERE playlistId = :playlistId ORDER BY position ASC, rowId ASC")
    suspend fun getTracksForPlaylist(playlistId: String): List<LocalPlaylistTrackEntity>

    @Query("SELECT COALESCE(MAX(position), -1) FROM local_playlist_tracks WHERE playlistId = :playlistId")
    suspend fun getMaxPosition(playlistId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylist(playlist: LocalPlaylistEntity)

    @Query("UPDATE local_playlists SET name = :name, updatedAt = :updatedAt WHERE id = :id")
    suspend fun renamePlaylist(id: String, name: String, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE local_playlists SET updatedAt = :updatedAt WHERE id = :id")
    suspend fun touchPlaylist(id: String, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM local_playlists WHERE id = :id")
    suspend fun deletePlaylist(id: String)

    @Query("DELETE FROM local_playlist_tracks WHERE playlistId = :playlistId")
    suspend fun deleteTracksForPlaylist(playlistId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTrack(track: LocalPlaylistTrackEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTracks(tracks: List<LocalPlaylistTrackEntity>)

    @Query("DELETE FROM local_playlist_tracks WHERE rowId = :rowId")
    suspend fun deleteTrackByRowId(rowId: Long)
}

@Dao
interface RecentlyPlayedDao {
    @Query("SELECT * FROM recently_played ORDER BY playedAt DESC LIMIT 50")
    fun observeRecent(): Flow<List<RecentlyPlayedEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: RecentlyPlayedEntity)

    @Query(
        """
        DELETE FROM recently_played
        WHERE videoId NOT IN (
            SELECT videoId FROM recently_played ORDER BY playedAt DESC LIMIT :limit
        )
        """
    )
    suspend fun trimToLimit(limit: Int = RecentlyPlayedPolicy.MAX_ENTRIES)
}

@Dao
interface DownloadedTrackDao {
    @Query("SELECT * FROM downloaded_tracks ORDER BY downloadedAt DESC")
    fun observeAll(): Flow<List<DownloadedTrackEntity>>

    @Query("SELECT * FROM downloaded_tracks")
    suspend fun getAll(): List<DownloadedTrackEntity>

    @Query("SELECT * FROM downloaded_tracks WHERE videoId = :videoId LIMIT 1")
    suspend fun getByVideoId(videoId: String): DownloadedTrackEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DownloadedTrackEntity)

    @Query("UPDATE downloaded_tracks SET progress = :progress, sizeBytes = :sizeBytes WHERE videoId = :videoId")
    suspend fun updateProgress(videoId: String, progress: Int, sizeBytes: Long)

    @Query("UPDATE downloaded_tracks SET status = :status, progress = :progress WHERE videoId = :videoId")
    suspend fun updateStatus(videoId: String, status: String, progress: Int)

    @Query("UPDATE downloaded_tracks SET isAutoDownload = 0 WHERE videoId = :videoId")
    suspend fun markAsManual(videoId: String)

    @Query("DELETE FROM downloaded_tracks WHERE videoId = :videoId")
    suspend fun deleteByVideoId(videoId: String)

    @Query("DELETE FROM downloaded_tracks")
    suspend fun clearAll()
}

@Entity(
    tableName = "room_chat_messages",
    indices = [
        androidx.room.Index(value = ["roomCode", "timestampMs"]),
        androidx.room.Index(value = ["roomCode"])
    ]
)
data class RoomChatMessageEntity(
    @PrimaryKey val id: String,
    val roomCode: String,
    val senderUid: String,
    val senderNameEnc: String,
    val senderAvatar: String,
    val textEnc: String,
    val timestampMs: Long,
    val reactionsEnc: String,
    val replyToId: String,
    val replyToAuthorEnc: String,
    val replyToTextEnc: String,
    val sharedTrackEnc: String,
    val mediaType: String,
    val mediaUrlEnc: String,
    val previewUrlEnc: String,
    val localMediaPath: String,
    val mediaWidth: Int,
    val mediaHeight: Int,
    val editedAtMs: Long,
    val sendStatus: String,
    val sendError: String
)

@Dao
interface RoomChatMessageDao {
    @Query("SELECT * FROM room_chat_messages WHERE roomCode = :roomCode ORDER BY timestampMs ASC")
    fun observeByRoom(roomCode: String): Flow<List<RoomChatMessageEntity>>

    @Query("SELECT * FROM room_chat_messages WHERE roomCode = :roomCode ORDER BY timestampMs ASC")
    suspend fun getByRoom(roomCode: String): List<RoomChatMessageEntity>

    @Query("SELECT * FROM room_chat_messages WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): RoomChatMessageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: RoomChatMessageEntity)

    @Query("DELETE FROM room_chat_messages WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM room_chat_messages WHERE roomCode = :roomCode")
    suspend fun deleteByRoom(roomCode: String)

    @Query("SELECT DISTINCT roomCode FROM room_chat_messages")
    suspend fun getDistinctRoomCodes(): List<String>

    @Query(
        """
        DELETE FROM room_chat_messages
        WHERE roomCode = :roomCode
        AND id NOT IN (
            SELECT id FROM room_chat_messages
            WHERE roomCode = :roomCode
            ORDER BY timestampMs DESC
            LIMIT :limit
        )
        """
    )
    suspend fun trimRoomToLimit(roomCode: String, limit: Int = 200)
}

@Database(
    entities = [
        LikedSongEntity::class,
        ListenAgainEntity::class,
        RecentEmojiEntity::class,
        RecentRoomEntity::class,
        CachedLyricsEntity::class,
        SearchHistoryEntity::class,
        LocalPlaylistEntity::class,
        LocalPlaylistTrackEntity::class,
        RecentlyPlayedEntity::class,
        DownloadedTrackEntity::class,
        RoomChatMessageEntity::class
    ],
    version = 7,
    exportSchema = false
)
abstract class SameBeatDatabase : RoomDatabase() {
    abstract fun likedSongDao(): LikedSongDao
    abstract fun listenAgainDao(): ListenAgainDao
    abstract fun recentEmojiDao(): RecentEmojiDao
    abstract fun recentRoomDao(): RecentRoomDao
    abstract fun lyricsDao(): LyricsDao
    abstract fun searchHistoryDao(): SearchHistoryDao
    abstract fun localPlaylistDao(): LocalPlaylistDao
    abstract fun recentlyPlayedDao(): RecentlyPlayedDao
    abstract fun downloadedTrackDao(): DownloadedTrackDao
    abstract fun roomChatMessageDao(): RoomChatMessageDao

    companion object {
        @Volatile
        private var instance: SameBeatDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cached_lyrics` (
                        `videoId` TEXT NOT NULL,
                        `sourceLabel` TEXT NOT NULL,
                        `syncedLrc` TEXT NOT NULL,
                        `plainLyrics` TEXT NOT NULL,
                        `cachedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`videoId`)
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `cached_lyrics` ADD COLUMN `preferredProvider` TEXT NOT NULL DEFAULT 'AUTO'")
                db.execSQL("ALTER TABLE `cached_lyrics` ADD COLUMN `syncOffsetMs` INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `search_history` (
                        `normalizedKey` TEXT NOT NULL,
                        `query` TEXT NOT NULL,
                        `searchedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`normalizedKey`)
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `local_playlists` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `local_playlist_tracks` (
                        `rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `playlistId` TEXT NOT NULL,
                        `videoId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `artist` TEXT NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `artworkUrl` TEXT NOT NULL,
                        `position` INTEGER NOT NULL,
                        `addedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_local_playlist_tracks_playlistId` ON `local_playlist_tracks` (`playlistId`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `recently_played` (
                        `videoId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `artist` TEXT NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `artworkUrl` TEXT NOT NULL,
                        `playedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`videoId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `downloaded_tracks` (
                        `videoId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `artist` TEXT NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `artworkUrl` TEXT NOT NULL,
                        `storageType` TEXT NOT NULL,
                        `localPath` TEXT NOT NULL,
                        `mimeType` TEXT NOT NULL,
                        `sizeBytes` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `progress` INTEGER NOT NULL,
                        `downloadedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`videoId`)
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `downloaded_tracks` ADD COLUMN `isAutoDownload` INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `room_chat_messages` (
                        `id` TEXT NOT NULL,
                        `roomCode` TEXT NOT NULL,
                        `senderUid` TEXT NOT NULL,
                        `senderNameEnc` TEXT NOT NULL,
                        `senderAvatar` TEXT NOT NULL,
                        `textEnc` TEXT NOT NULL,
                        `timestampMs` INTEGER NOT NULL,
                        `reactionsEnc` TEXT NOT NULL,
                        `replyToId` TEXT NOT NULL,
                        `replyToAuthorEnc` TEXT NOT NULL,
                        `replyToTextEnc` TEXT NOT NULL,
                        `sharedTrackEnc` TEXT NOT NULL,
                        `mediaType` TEXT NOT NULL,
                        `mediaUrlEnc` TEXT NOT NULL,
                        `previewUrlEnc` TEXT NOT NULL,
                        `localMediaPath` TEXT NOT NULL,
                        `mediaWidth` INTEGER NOT NULL,
                        `mediaHeight` INTEGER NOT NULL,
                        `editedAtMs` INTEGER NOT NULL,
                        `sendStatus` TEXT NOT NULL,
                        `sendError` TEXT NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_room_chat_messages_roomCode_timestampMs` ON `room_chat_messages` (`roomCode`, `timestampMs`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_room_chat_messages_roomCode` ON `room_chat_messages` (`roomCode`)"
                )
            }
        }

        fun getInstance(context: Context): SameBeatDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SameBeatDatabase::class.java,
                    "samebeat.db"
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7
                    )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}
