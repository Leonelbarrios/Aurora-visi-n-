package com.example.data.local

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
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "playlist_tracks",
    primaryKeys = ["playlistId", "trackUri"]
)
data class PlaylistTrackCrossRef(
    val playlistId: Long,
    val trackUri: String,
    val sortOrder: Int
)

@Entity(tableName = "track_stats")
data class TrackStatsEntity(
    @PrimaryKey val trackUri: String,
    val isFavorite: Boolean = false,
    val playCount: Int = 0,
    val lastPlayedAtMs: Long = 0L
)

@Entity(tableName = "video_history")
data class VideoHistoryEntity(
    @PrimaryKey val videoUri: String,
    val title: String,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val lastPlayedAtMs: Long = 0L,
    val isFavorite: Boolean = false,
    val isCompleted: Boolean = false
)

@Entity(tableName = "video_collections")
data class VideoCollectionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "video_collection_items",
    primaryKeys = ["collectionId", "videoUri"]
)
data class VideoCollectionItemEntity(
    val collectionId: Long,
    val videoUri: String,
    val sortOrder: Int
)

@Dao
interface AuroraDao {

    @Query("SELECT * FROM playlists ORDER BY createdAtMs DESC")
    fun observePlaylists(): Flow<List<PlaylistEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Query("UPDATE playlists SET name = :newName WHERE id = :playlistId")
    suspend fun renamePlaylist(playlistId: Long, newName: String)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: Long)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun clearPlaylistTracks(playlistId: Long)

    @Query("SELECT * FROM playlist_tracks ORDER BY sortOrder ASC")
    fun observeAllPlaylistRefs(): Flow<List<PlaylistTrackCrossRef>>

    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun getMaxSortOrder(playlistId: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistTrack(ref: PlaylistTrackCrossRef)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistTracks(refs: List<PlaylistTrackCrossRef>)

    @Transaction
    suspend fun replacePlaylistOrder(playlistId: Long, reindexed: List<PlaylistTrackCrossRef>) {
        clearPlaylistTracks(playlistId)
        insertPlaylistTracks(reindexed)
    }

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId AND trackUri = :trackUri")
    suspend fun removeTrackFromPlaylist(playlistId: Long, trackUri: String)

    @Query("SELECT * FROM track_stats WHERE isFavorite = 1 ORDER BY lastPlayedAtMs DESC")
    fun observeFavorites(): Flow<List<TrackStatsEntity>>

    @Query("SELECT * FROM track_stats WHERE lastPlayedAtMs > 0 ORDER BY lastPlayedAtMs DESC LIMIT 30")
    fun observeRecentlyPlayed(): Flow<List<TrackStatsEntity>>

    @Query("SELECT * FROM track_stats WHERE trackUri = :trackUri LIMIT 1")
    suspend fun getStatsForTrack(trackUri: String): TrackStatsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrackStats(stats: TrackStatsEntity)

    // --- Video History & Favorites ---
    @Query("SELECT * FROM video_history ORDER BY lastPlayedAtMs DESC")
    fun observeVideoHistory(): Flow<List<VideoHistoryEntity>>

    @Query("SELECT * FROM video_history WHERE isFavorite = 1 ORDER BY lastPlayedAtMs DESC")
    fun observeFavoriteVideos(): Flow<List<VideoHistoryEntity>>

    @Query("SELECT * FROM video_history WHERE videoUri = :videoUri LIMIT 1")
    suspend fun getVideoHistory(videoUri: String): VideoHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVideoHistory(entry: VideoHistoryEntity)

    @Query("UPDATE video_history SET positionMs = 0, isCompleted = 0 WHERE videoUri = :videoUri")
    suspend fun clearVideoResumeProgress(videoUri: String)

    @Query("UPDATE video_history SET positionMs = 0, lastPlayedAtMs = 0, isCompleted = 0")
    suspend fun clearAllVideoWatchHistory()

    @Query("DELETE FROM video_history WHERE videoUri = :videoUri")
    suspend fun deleteVideoHistory(videoUri: String)

    // --- Video Collections ---
    @Query("SELECT * FROM video_collections ORDER BY createdAtMs DESC")
    fun observeVideoCollections(): Flow<List<VideoCollectionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVideoCollection(collection: VideoCollectionEntity): Long

    @Query("UPDATE video_collections SET name = :newName WHERE id = :collectionId")
    suspend fun renameVideoCollection(collectionId: Long, newName: String)

    @Query("DELETE FROM video_collections WHERE id = :collectionId")
    suspend fun deleteVideoCollection(collectionId: Long)

    @Query("DELETE FROM video_collection_items WHERE collectionId = :collectionId")
    suspend fun clearVideoCollectionItems(collectionId: Long)

    @Query("SELECT * FROM video_collection_items ORDER BY sortOrder ASC")
    fun observeAllVideoCollectionItems(): Flow<List<VideoCollectionItemEntity>>

    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM video_collection_items WHERE collectionId = :collectionId")
    suspend fun getMaxVideoCollectionSortOrder(collectionId: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVideoCollectionItem(ref: VideoCollectionItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVideoCollectionItems(refs: List<VideoCollectionItemEntity>)

    @Transaction
    suspend fun replaceVideoCollectionOrder(collectionId: Long, reindexed: List<VideoCollectionItemEntity>) {
        clearVideoCollectionItems(collectionId)
        insertVideoCollectionItems(reindexed)
    }

    @Query("DELETE FROM video_collection_items WHERE collectionId = :collectionId AND videoUri = :videoUri")
    suspend fun removeVideoFromCollection(collectionId: Long, videoUri: String)
}

@Database(
    entities = [
        PlaylistEntity::class,
        PlaylistTrackCrossRef::class,
        TrackStatsEntity::class,
        VideoHistoryEntity::class,
        VideoCollectionEntity::class,
        VideoCollectionItemEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class AuroraDatabase : RoomDatabase() {
    abstract fun auroraDao(): AuroraDao

    fun shrinkMemory() {
        runCatching {
            openHelper.writableDatabase.query("PRAGMA shrink_memory").close()
        }
    }

    companion object {
        @Volatile
        private var instance: AuroraDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `video_history` (
                        `videoUri` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `positionMs` INTEGER NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `lastPlayedAtMs` INTEGER NOT NULL,
                        `isFavorite` INTEGER NOT NULL,
                        `isCompleted` INTEGER NOT NULL,
                        PRIMARY KEY(`videoUri`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `video_collections` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `video_collection_items` (
                        `collectionId` INTEGER NOT NULL,
                        `videoUri` TEXT NOT NULL,
                        `sortOrder` INTEGER NOT NULL,
                        PRIMARY KEY(`collectionId`, `videoUri`)
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): AuroraDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AuroraDatabase::class.java,
                    "aurora_music.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
