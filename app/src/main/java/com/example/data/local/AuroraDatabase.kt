package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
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
    primaryKeys = ["playlistId", "trackUri"],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["playlistId"], name = "index_playlist_tracks_playlistId"),
        Index(value = ["trackUri"], name = "index_playlist_tracks_trackUri")
    ]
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
    val lastPlayedAtMs: Long = 0L,
    val totalListeningMs: Long = 0L,
    val completedCount: Int = 0,
    val partialCount: Int = 0
)

@Entity(
    tableName = "listening_events",
    indices = [
        Index(value = ["dayEpoch"], name = "index_listening_events_dayEpoch"),
        Index(value = ["trackUri"], name = "index_listening_events_trackUri")
    ]
)
data class ListeningEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val trackUri: String,
    val dayEpoch: Long,
    val playedAtMs: Long,
    val listenedMs: Long,
    val isStarted: Boolean,
    val isCompleted: Boolean,
    val isPartial: Boolean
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
    primaryKeys = ["collectionId", "videoUri"],
    foreignKeys = [
        ForeignKey(
            entity = VideoCollectionEntity::class,
            parentColumns = ["id"],
            childColumns = ["collectionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["collectionId"], name = "index_video_collection_items_collectionId"),
        Index(value = ["videoUri"], name = "index_video_collection_items_videoUri")
    ]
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

    @Transaction
    suspend fun deletePlaylistAtomic(playlistId: Long) {
        clearPlaylistTracks(playlistId)
        deletePlaylist(playlistId)
    }

    @Query("SELECT * FROM playlist_tracks ORDER BY sortOrder ASC")
    fun observeAllPlaylistRefs(): Flow<List<PlaylistTrackCrossRef>>

    @Query("SELECT * FROM playlist_tracks WHERE playlistId = :playlistId ORDER BY sortOrder ASC")
    suspend fun getPlaylistRefs(playlistId: Long): List<PlaylistTrackCrossRef>

    @Query("SELECT EXISTS(SELECT 1 FROM playlist_tracks WHERE playlistId = :playlistId AND trackUri = :trackUri)")
    suspend fun hasPlaylistTrack(playlistId: Long, trackUri: String): Boolean

    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun getMaxSortOrder(playlistId: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistTrack(ref: PlaylistTrackCrossRef)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistTracks(refs: List<PlaylistTrackCrossRef>)

    @Transaction
    suspend fun addTrackToPlaylistSafely(playlistId: Long, trackUri: String) {
        if (hasPlaylistTrack(playlistId, trackUri)) return
        val nextOrder = getMaxSortOrder(playlistId) + 1
        insertPlaylistTrack(
            PlaylistTrackCrossRef(
                playlistId = playlistId,
                trackUri = trackUri,
                sortOrder = nextOrder
            )
        )
    }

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

    @Query("SELECT * FROM track_stats")
    fun observeAllTrackStats(): Flow<List<TrackStatsEntity>>

    @Query("SELECT * FROM track_stats WHERE trackUri = :trackUri LIMIT 1")
    suspend fun getStatsForTrack(trackUri: String): TrackStatsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrackStats(stats: TrackStatsEntity)

    @Query("SELECT * FROM listening_events WHERE dayEpoch >= :minDayEpoch ORDER BY playedAtMs DESC")
    fun observeListeningEventsSince(minDayEpoch: Long): Flow<List<ListeningEventEntity>>

    @Query("SELECT * FROM listening_events ORDER BY playedAtMs DESC LIMIT 5000")
    fun observeAllListeningEvents(): Flow<List<ListeningEventEntity>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertListeningEvent(event: ListeningEventEntity)

    @Transaction
    suspend fun applyListeningDelta(
        trackUri: String,
        timestampMs: Long,
        dayEpoch: Long,
        listenedMs: Long,
        isStarted: Boolean,
        isCompleted: Boolean,
        isPartial: Boolean
    ) {
        val current = getStatsForTrack(trackUri)
        val safeMs = listenedMs.coerceAtLeast(0L)
        val updated = if (current == null) {
            TrackStatsEntity(
                trackUri = trackUri,
                isFavorite = false,
                playCount = if (isStarted) 1 else 0,
                lastPlayedAtMs = if (isStarted || safeMs > 0L) timestampMs else 0L,
                totalListeningMs = safeMs,
                completedCount = if (isCompleted) 1 else 0,
                partialCount = if (isPartial) 1 else 0
            )
        } else {
            current.copy(
                playCount = current.playCount + if (isStarted) 1 else 0,
                lastPlayedAtMs = if (isStarted || safeMs > 0L) maxOf(current.lastPlayedAtMs, timestampMs) else current.lastPlayedAtMs,
                totalListeningMs = current.totalListeningMs + safeMs,
                completedCount = current.completedCount + if (isCompleted) 1 else 0,
                partialCount = current.partialCount + if (isPartial) 1 else 0
            )
        }
        upsertTrackStats(updated)
        if (isStarted || isCompleted || isPartial || safeMs >= 1_000L) {
            insertListeningEvent(
                ListeningEventEntity(
                    trackUri = trackUri,
                    dayEpoch = dayEpoch,
                    playedAtMs = timestampMs,
                    listenedMs = safeMs,
                    isStarted = isStarted,
                    isCompleted = isCompleted,
                    isPartial = isPartial
                )
            )
        }
    }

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

    @Query("DELETE FROM video_collection_items WHERE videoUri = :videoUri")
    suspend fun removeVideoFromAllCollections(videoUri: String)

    @Transaction
    suspend fun deleteVideoRecords(videoUri: String) {
        deleteVideoHistory(videoUri)
        removeVideoFromAllCollections(videoUri)
    }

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

    @Transaction
    suspend fun deleteVideoCollectionAtomic(collectionId: Long) {
        clearVideoCollectionItems(collectionId)
        deleteVideoCollection(collectionId)
    }

    @Query("SELECT * FROM video_collection_items ORDER BY sortOrder ASC")
    fun observeAllVideoCollectionItems(): Flow<List<VideoCollectionItemEntity>>

    @Query("SELECT * FROM video_collection_items WHERE collectionId = :collectionId ORDER BY sortOrder ASC")
    suspend fun getVideoCollectionItems(collectionId: Long): List<VideoCollectionItemEntity>

    @Query("SELECT videoUri FROM video_collection_items WHERE collectionId = :collectionId")
    suspend fun getVideoCollectionUris(collectionId: Long): List<String>

    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM video_collection_items WHERE collectionId = :collectionId")
    suspend fun getMaxVideoCollectionSortOrder(collectionId: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVideoCollectionItem(ref: VideoCollectionItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVideoCollectionItems(refs: List<VideoCollectionItemEntity>)

    @Transaction
    suspend fun addVideosToCollectionSafely(collectionId: Long, videoUris: Collection<String>) {
        if (videoUris.isEmpty()) return
        val existing = getVideoCollectionUris(collectionId).toHashSet()
        var nextOrder = getMaxVideoCollectionSortOrder(collectionId) + 1
        val refs = videoUris.asSequence()
            .distinct()
            .filter { it.isNotBlank() && it !in existing }
            .map { uri ->
                VideoCollectionItemEntity(
                    collectionId = collectionId,
                    videoUri = uri,
                    sortOrder = nextOrder++
                )
            }
            .toList()
        if (refs.isNotEmpty()) {
            insertVideoCollectionItems(refs)
        }
    }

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
        ListeningEventEntity::class,
        VideoHistoryEntity::class,
        VideoCollectionEntity::class,
        VideoCollectionItemEntity::class
    ],
    version = 4,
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

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Non-destructive rebuild of playlist_tracks with FK cascade & indices while pruning dangling refs
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `playlist_tracks_new` (
                        `playlistId` INTEGER NOT NULL,
                        `trackUri` TEXT NOT NULL,
                        `sortOrder` INTEGER NOT NULL,
                        PRIMARY KEY(`playlistId`, `trackUri`),
                        FOREIGN KEY(`playlistId`) REFERENCES `playlists`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT OR IGNORE INTO `playlist_tracks_new` (`playlistId`, `trackUri`, `sortOrder`)
                    SELECT pt.`playlistId`, pt.`trackUri`, pt.`sortOrder`
                    FROM `playlist_tracks` pt
                    INNER JOIN `playlists` p ON p.`id` = pt.`playlistId`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `playlist_tracks`")
                db.execSQL("ALTER TABLE `playlist_tracks_new` RENAME TO `playlist_tracks`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_playlist_tracks_playlistId` ON `playlist_tracks` (`playlistId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_playlist_tracks_trackUri` ON `playlist_tracks` (`trackUri`)"
                )

                // Non-destructive rebuild of video_collection_items with FK cascade & indices while pruning dangling refs
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `video_collection_items_new` (
                        `collectionId` INTEGER NOT NULL,
                        `videoUri` TEXT NOT NULL,
                        `sortOrder` INTEGER NOT NULL,
                        PRIMARY KEY(`collectionId`, `videoUri`),
                        FOREIGN KEY(`collectionId`) REFERENCES `video_collections`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT OR IGNORE INTO `video_collection_items_new` (`collectionId`, `videoUri`, `sortOrder`)
                    SELECT vci.`collectionId`, vci.`videoUri`, vci.`sortOrder`
                    FROM `video_collection_items` vci
                    INNER JOIN `video_collections` vc ON vc.`id` = vci.`collectionId`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `video_collection_items`")
                db.execSQL("ALTER TABLE `video_collection_items_new` RENAME TO `video_collection_items`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_video_collection_items_collectionId` ON `video_collection_items` (`collectionId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_video_collection_items_videoUri` ON `video_collection_items` (`videoUri`)"
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Non-destructive incremental columns on track_stats: preserves all existing rows
                db.execSQL("ALTER TABLE `track_stats` ADD COLUMN `totalListeningMs` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `track_stats` ADD COLUMN `completedCount` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `track_stats` ADD COLUMN `partialCount` INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `listening_events` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `trackUri` TEXT NOT NULL,
                        `dayEpoch` INTEGER NOT NULL,
                        `playedAtMs` INTEGER NOT NULL,
                        `listenedMs` INTEGER NOT NULL,
                        `isStarted` INTEGER NOT NULL,
                        `isCompleted` INTEGER NOT NULL,
                        `isPartial` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_listening_events_dayEpoch` ON `listening_events` (`dayEpoch`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_listening_events_trackUri` ON `listening_events` (`trackUri`)"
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
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
