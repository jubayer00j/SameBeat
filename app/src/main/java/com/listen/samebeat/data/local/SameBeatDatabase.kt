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

@Database(
    entities = [
        LikedSongEntity::class,
        ListenAgainEntity::class,
        RecentEmojiEntity::class,
        RecentRoomEntity::class,
        CachedLyricsEntity::class,
        SearchHistoryEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class SameBeatDatabase : RoomDatabase() {
    abstract fun likedSongDao(): LikedSongDao
    abstract fun listenAgainDao(): ListenAgainDao
    abstract fun recentEmojiDao(): RecentEmojiDao
    abstract fun recentRoomDao(): RecentRoomDao
    abstract fun lyricsDao(): LyricsDao
    abstract fun searchHistoryDao(): SearchHistoryDao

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

        fun getInstance(context: Context): SameBeatDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SameBeatDatabase::class.java,
                    "samebeat.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}
