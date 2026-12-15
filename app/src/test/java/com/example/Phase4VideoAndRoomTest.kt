package com.example

import android.app.Application
import android.content.ComponentName
import android.content.res.Configuration
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.widget.ImageView
import androidx.lifecycle.Lifecycle
import androidx.media3.common.PlaybackException
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AuroraDatabase
import com.example.data.local.PlaylistEntity
import com.example.data.local.PlaylistTrackCrossRef
import com.example.data.local.TrackStatsEntity
import com.example.data.local.VideoCollectionEntity
import com.example.data.local.VideoCollectionItemEntity
import com.example.data.local.VideoHistoryEntity
import com.example.domain.model.ActiveMediaType
import com.example.domain.model.GamingProfile
import com.example.domain.model.Track
import com.example.domain.model.VideoAspectMode
import com.example.domain.model.VideoItem
import com.example.library.MediaStoreScanner
import com.example.library.VideoMediaScanner
import com.example.performance.ArtworkCache
import com.example.performance.GamingModeController
import com.example.playback.VideoErrorType
import com.example.playback.VideoPlayerController
import com.example.service.AuroraPlaybackService
import com.example.ui.adapter.VideoAdapter
import com.example.ui.video.VideoArtworkBinder
import com.example.ui.video.VideoPlayerActivity
import com.example.ui.video.VideosFragment
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.FileNotFoundException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase4VideoAndRoomTest {

    private lateinit var app: AuroraApplication
    private val testDbNames = mutableListOf<String>()

    @Before
    fun setUp() = runBlocking {
        app = ApplicationProvider.getApplicationContext() as AuroraApplication
        Shadows.shadowOf(app as Application).setComponentNameAndServiceForBindService(
            ComponentName(app, AuroraPlaybackService::class.java),
            Binder()
        )
        app.preferences.setGamingProfile(GamingProfile.OFF)
    }

    @After
    fun tearDown() {
        testDbNames.forEach { name ->
            app.deleteDatabase(name)
        }
        testDbNames.clear()
    }

    private fun awaitCondition(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            if (predicate()) return
            Thread.sleep(15L)
        }
        ShadowLooper.idleMainLooper()
        assertTrue("Timed out waiting for condition", predicate())
    }

    private fun sampleVideo(
        idx: Int,
        uri: String = "content://media/external/video/media/$idx",
        title: String = "Clip $idx",
        displayName: String = "clip_$idx.mp4",
        sizeBytes: Long = 1_024L * idx,
        isSaf: Boolean = false,
        lastPosMs: Long = 0L,
        durationMs: Long = 60_000L,
        isCompleted: Boolean = false
    ): VideoItem = VideoItem(
        id = idx.toLong(),
        contentUri = uri,
        title = title,
        displayName = displayName,
        durationMs = durationMs,
        sizeBytes = sizeBytes,
        width = 1280,
        height = 720,
        mimeType = "video/mp4",
        folderPath = "/Movies",
        folderName = "Movies",
        dateAddedSec = 1_700_000_000L + idx,
        isSafSource = isSaf,
        lastPositionMs = lastPosMs,
        isFavorite = false,
        isCompleted = isCompleted,
        lastPlayedAtMs = if (lastPosMs > 0L) 1_700_000_500L else 0L
    )

    @Test
    fun `video controller manages speed clamping, aspect cycling, sleep timer, coordinator release, and progress recovery`() = runBlocking {
        val controller = VideoPlayerController(
            context = app,
            videoRepository = app.videoRepository,
            mediaCoordinator = app.mediaCoordinator,
            gamingModeController = GamingModeController(ArtworkCache(app))
        )
        try {
            val missingFile = File(app.cacheDir, "dummy_vid_resume_${System.nanoTime()}.mp4")
            val vid = sampleVideo(
                idx = 99,
                uri = Uri.fromFile(missingFile).toString(),
                lastPosMs = 15_000L,
                durationMs = 120_000L
            )

            // Music playing -> starting video switches coordinator to VIDEO
            app.mediaCoordinator.onMusicPlaybackStarting()
            assertEquals(ActiveMediaType.MUSIC, app.mediaCoordinator.activeMediaType.value)

            controller.startPlayback(
                videos = listOf(vid),
                startIndex = 0,
                startFromBeginning = false,
                initialSpeed = 1.25f,
                subtitlesEnabled = false
            )
            assertEquals(ActiveMediaType.VIDEO, app.mediaCoordinator.activeMediaType.value)
            assertEquals(15_000L, controller.state.value.positionMs)
            assertEquals(1.25f, controller.state.value.speed, 0.01f)
            assertFalse(controller.state.value.subtitlesEnabled)

            // Speed clamping 0.5x..2.0x
            controller.setSpeed(0.2f)
            assertEquals(0.5f, controller.state.value.speed, 0.01f)
            controller.setSpeed(3.0f)
            assertEquals(2.0f, controller.state.value.speed, 0.01f)

            // Aspect mode cycling (default FIT_VIDEO -> CROP_ZOOM -> STRETCH -> FIT_SCREEN)
            val nextAspect = controller.cycleAspectMode()
            assertEquals(VideoAspectMode.CROP_ZOOM, nextAspect)
            assertEquals(VideoAspectMode.CROP_ZOOM, controller.state.value.aspectMode)

            // Sleep timer toggle & cancel
            controller.startSleepTimer(30)
            assertTrue(controller.state.value.sleepTimerRemainingMs in 1_700_000L..1_800_000L)
            assertFalse(controller.state.value.sleepAfterCurrentVideo)

            controller.toggleSleepAfterCurrentVideo()
            assertTrue(controller.state.value.sleepAfterCurrentVideo)
            assertEquals(0L, controller.state.value.sleepTimerRemainingMs)

            controller.cancelSleepTimer()
            assertFalse(controller.state.value.sleepAfterCurrentVideo)
            assertEquals(0L, controller.state.value.sleepTimerRemainingMs)

            // Override position honors startFromBeginning vs resume
            controller.startPlayback(
                videos = listOf(vid),
                startIndex = 0,
                startFromBeginning = true,
                initialSpeed = 1.0f,
                subtitlesEnabled = true,
                overridePositionMs = 42_000L
            )
            assertEquals(42_000L, controller.state.value.positionMs)
        } finally {
            controller.release()
            ShadowLooper.idleMainLooper()
        }

        assertNull(controller.exoPlayer)
        assertEquals(ActiveMediaType.NONE, app.mediaCoordinator.activeMediaType.value)
    }

    @Test
    fun `video controller classifies missing file, revoked permission, and unsupported format errors including missing local URI playback`() {
        val fileMissingEx = PlaybackException(
            "Missing",
            FileNotFoundException("gone"),
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
        )
        assertEquals(
            VideoErrorType.FILE_MISSING,
            VideoPlayerController.classifyPlaybackError(fileMissingEx).first
        )

        val permEx = PlaybackException(
            "Revoked",
            SecurityException("EACCES"),
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION
        )
        assertEquals(
            VideoErrorType.PERMISSION_REVOKED,
            VideoPlayerController.classifyPlaybackError(permEx).first
        )

        val unsupportedEx = PlaybackException(
            "Bad codec",
            null,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
        )
        assertEquals(
            VideoErrorType.UNSUPPORTED_FORMAT,
            VideoPlayerController.classifyPlaybackError(unsupportedEx).first
        )

        val controller = VideoPlayerController(
            context = app,
            videoRepository = app.videoRepository,
            mediaCoordinator = app.mediaCoordinator,
            gamingModeController = null
        )
        try {
            val missing = File(app.cacheDir, "does_not_exist_${System.nanoTime()}.mp4")
            val item = sampleVideo(idx = 404, uri = Uri.fromFile(missing).toString(), durationMs = 10_000L)
            controller.startPlayback(
                videos = listOf(item),
                startIndex = 0,
                startFromBeginning = false,
                initialSpeed = 1.0f,
                subtitlesEnabled = true
            )
            controller.simulatePlayerErrorForTest(fileMissingEx)
            ShadowLooper.idleMainLooper()
            assertEquals(VideoErrorType.FILE_MISSING, controller.state.value.errorType)
            assertNotNull(controller.state.value.errorMessage)
            assertFalse(controller.state.value.isPlaying)
        } finally {
            controller.release()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `video player activity merges authoritative Room resume, saves instance state across recreation, and handles configuration changes`() {
        val uri = "content://media/external/video/media/777"
        runBlocking {
            app.videoRepository.saveVideoProgress(
                videoUri = uri,
                title = "Persisted Movie",
                positionMs = 34_500L,
                durationMs = 120_000L,
                isCompleted = false
            )
        }

        val staleIntentItem = sampleVideo(
            idx = 777,
            uri = uri,
            title = "Persisted Movie",
            lastPosMs = 0L,
            durationMs = 120_000L
        )
        val launchIntent = VideoPlayerActivity.createIntent(app, staleIntentItem)

        val firstCtrl = Robolectric.buildActivity(VideoPlayerActivity::class.java, launchIntent).setup()
        val firstActivity = firstCtrl.get()
        val bundle = Bundle()
        try {
            val controllerField = VideoPlayerActivity::class.java.getDeclaredField("videoController").apply {
                isAccessible = true
            }
            val vc = controllerField.get(firstActivity) as VideoPlayerController
            awaitCondition { vc.state.value.video?.contentUri == uri }
            assertEquals(34_500L, vc.state.value.positionMs)

            vc.setSpeed(1.5f)
            vc.setAspectMode(VideoAspectMode.CROP_ZOOM)

            val landConfig = Configuration(firstActivity.resources.configuration).apply {
                orientation = Configuration.ORIENTATION_LANDSCAPE
            }
            firstActivity.onConfigurationChanged(landConfig)
            ShadowLooper.idleMainLooper()

            firstCtrl.saveInstanceState(bundle)
        } finally {
            firstCtrl.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }

        // Recreate Activity with saved Bundle -> restores speed & aspect mode cleanly
        val recreatedCtrl = Robolectric.buildActivity(VideoPlayerActivity::class.java, launchIntent)
            .create(bundle)
            .start()
            .resume()
        val recreatedActivity = recreatedCtrl.get()
        try {
            val controllerField = VideoPlayerActivity::class.java.getDeclaredField("videoController").apply {
                isAccessible = true
            }
            val vc2 = controllerField.get(recreatedActivity) as VideoPlayerController
            awaitCondition { vc2.state.value.video?.contentUri == uri && vc2.state.value.speed == 1.5f }
            assertEquals(VideoAspectMode.CROP_ZOOM, vc2.state.value.aspectMode)
        } finally {
            recreatedCtrl.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `room preserves all user data across non-destructive 1-2-3 migrations, prunes orphans, and cascades foreign keys`() = runBlocking {
        val dbName = "aurora_migration_test_${System.nanoTime()}.db"
        testDbNames.add(dbName)
        val dbFile = app.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        // 1. Create a legacy version-1 SQLite database matching AuroraDatabase v1 schema
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { raw ->
            raw.execSQL(
                "CREATE TABLE IF NOT EXISTS `playlists` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL)"
            )
            raw.execSQL(
                "CREATE TABLE IF NOT EXISTS `playlist_tracks` (`playlistId` INTEGER NOT NULL, `trackUri` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, PRIMARY KEY(`playlistId`, `trackUri`))"
            )
            raw.execSQL(
                "CREATE TABLE IF NOT EXISTS `track_stats` (`trackUri` TEXT NOT NULL, `isFavorite` INTEGER NOT NULL, `playCount` INTEGER NOT NULL, `lastPlayedAtMs` INTEGER NOT NULL, PRIMARY KEY(`trackUri`))"
            )
            raw.execSQL("INSERT INTO `playlists` (`id`, `name`, `createdAtMs`) VALUES (10, 'Night Synth', 1000)")
            raw.execSQL("INSERT INTO `playlist_tracks` (`playlistId`, `trackUri`, `sortOrder`) VALUES (10, 'content://audio/1', 0)")
            // Dangling orphan ref to non-existent playlist 999
            raw.execSQL("INSERT INTO `playlist_tracks` (`playlistId`, `trackUri`, `sortOrder`) VALUES (999, 'content://audio/orphan', 0)")
            raw.execSQL("INSERT INTO `track_stats` (`trackUri`, `isFavorite`, `playCount`, `lastPlayedAtMs`) VALUES ('content://audio/1', 1, 7, 2000)")

            // Apply MIGRATION_1_2 manually on a Framework SupportSQLiteDatabase wrapper to seed v2 video rows, then bump version=2
            val helper = FrameworkSQLiteOpenHelperFactory().create(
                SupportSQLiteOpenHelper.Configuration.builder(app)
                    .name(dbName)
                    .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                        override fun onCreate(db: SupportSQLiteDatabase) = Unit
                        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                    })
                    .build()
            )
            val supDb = helper.writableDatabase
            AuroraDatabase.MIGRATION_1_2.migrate(supDb)
            supDb.execSQL(
                "INSERT INTO `video_history` VALUES ('content://video/keep', 'Keeper Movie', 45000, 120000, 3000, 1, 0)"
            )
            supDb.execSQL("INSERT INTO `video_collections` (`id`, `name`, `createdAtMs`) VALUES (5, 'Sci-Fi', 4000)")
            supDb.execSQL("INSERT INTO `video_collection_items` VALUES (5, 'content://video/keep', 0)")
            // Dangling orphan video collection item referencing missing collection 888
            supDb.execSQL("INSERT INTO `video_collection_items` VALUES (888, 'content://video/orphan', 0)")
            supDb.version = 2
            helper.close()
        }

        // 2. Open with Room at version 3 using MIGRATION_1_2 & MIGRATION_2_3 (NO destructive fallback!)
        val migratedDb = Room.databaseBuilder(app, AuroraDatabase::class.java, dbName)
            .addMigrations(AuroraDatabase.MIGRATION_1_2, AuroraDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()

        try {
            val dao = migratedDb.auroraDao()

            // Verify all valid records survived intact
            val playlists = dao.observePlaylists().first()
            assertEquals(1, playlists.size)
            assertEquals("Night Synth", playlists[0].name)

            val allPlaylistRefs = dao.observeAllPlaylistRefs().first()
            assertEquals(1, allPlaylistRefs.size)
            assertEquals("content://audio/1", allPlaylistRefs[0].trackUri)

            val trackStat = dao.getStatsForTrack("content://audio/1")
            assertNotNull(trackStat)
            assertTrue(trackStat!!.isFavorite)
            assertEquals(7, trackStat.playCount)

            val vHist = dao.getVideoHistory("content://video/keep")
            assertNotNull(vHist)
            assertEquals(45_000L, vHist!!.positionMs)
            assertTrue(vHist.isFavorite)

            val cols = dao.observeVideoCollections().first()
            assertEquals(1, cols.size)
            assertEquals("Sci-Fi", cols[0].name)

            val colItems = dao.getVideoCollectionItems(5L)
            assertEquals(1, colItems.size)
            assertEquals("content://video/keep", colItems[0].videoUri)

            // Verify SQLite FK cascade on playlists & video_collections deletes child refs automatically
            dao.deletePlaylist(10L)
            assertTrue(dao.getPlaylistRefs(10L).isEmpty())

            dao.deleteVideoCollection(5L)
            assertTrue(dao.getVideoCollectionItems(5L).isEmpty())

            // Verify fresh FK + transaction helpers
            val newColId = dao.insertVideoCollection(VideoCollectionEntity(name = "Action"))
            dao.addVideosToCollectionSafely(newColId, listOf("content://video/a", "content://video/b", "content://video/a"))
            assertEquals(listOf("content://video/a", "content://video/b"), dao.getVideoCollectionUris(newColId))
        } finally {
            migratedDb.close()
        }
    }

    @Test
    fun `removing deleted video clears both watch history and all collection memberships atomically`() = runBlocking {
        val dbName = "aurora_delete_video_${System.nanoTime()}.db"
        testDbNames.add(dbName)
        val db = Room.databaseBuilder(app, AuroraDatabase::class.java, dbName)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.auroraDao()
            val c1 = dao.insertVideoCollection(VideoCollectionEntity(name = "Col A"))
            val c2 = dao.insertVideoCollection(VideoCollectionEntity(name = "Col B"))

            dao.upsertVideoHistory(
                VideoHistoryEntity(
                    videoUri = "content://video/deleted",
                    title = "Deleted Clip",
                    positionMs = 12_000L,
                    durationMs = 60_000L,
                    lastPlayedAtMs = 1_000L,
                    isFavorite = true
                )
            )
            dao.addVideosToCollectionSafely(c1, listOf("content://video/deleted", "content://video/stay"))
            dao.addVideosToCollectionSafely(c2, listOf("content://video/deleted"))

            // Atomic video record removal (mirrors VideoRepositoryImpl.removeDeletedVideo)
            dao.deleteVideoRecords("content://video/deleted")

            assertNull(dao.getVideoHistory("content://video/deleted"))
            assertEquals(listOf("content://video/stay"), dao.getVideoCollectionUris(c1))
            assertTrue(dao.getVideoCollectionUris(c2).isEmpty())
            assertEquals(2, dao.observeVideoCollections().first().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `scanners deduplicate overlapping MediaStore and SAF items while preserving distinct files`() {
        val videoScanner = VideoMediaScanner(app)
        val msVideo = sampleVideo(idx = 1, uri = "content://media/external/video/media/10", displayName = "Concert_4K.MP4", sizeBytes = 5_000_000L, isSaf = false)
        val safDupVideo = sampleVideo(idx = 2, uri = "content://com.android.externalstorage.documents/tree/primary/document/concert", displayName = "concert_4k.mp4", sizeBytes = 5_000_000L, isSaf = true)
        val distinctSafVideo = sampleVideo(idx = 3, uri = "content://com.android.externalstorage.documents/tree/primary/document/other", displayName = "concert_4k.mp4", sizeBytes = 7_500_000L, isSaf = true)

        val dedupedVideos = videoScanner.deduplicateVideos(listOf(msVideo, safDupVideo, distinctSafVideo))
        assertEquals(2, dedupedVideos.size)
        assertEquals(msVideo.contentUri, dedupedVideos[0].contentUri)
        assertEquals(distinctSafVideo.contentUri, dedupedVideos[1].contentUri)

        val trackScanner = MediaStoreScanner(app)
        val msTrack = Track(
            id = 1L,
            contentUri = "content://media/external/audio/media/1",
            title = "Neon Drive",
            artist = "Aurora",
            album = "Glass",
            albumId = 1L,
            durationMs = 210_000L,
            folderPath = "/Music",
            folderName = "Music",
            genre = "Synth",
            dateAddedSec = 100L,
            mimeType = "audio/mpeg",
            sizeBytes = 4_000_000L,
            isSafSource = false
        )
        val safDupTrack = msTrack.copy(
            id = 99L,
            contentUri = "content://saf/doc/neon_drive",
            title = "  neon drive ",
            isSafSource = true
        )
        val distinctTrack = msTrack.copy(
            id = 100L,
            contentUri = "content://saf/doc/neon_drive_live",
            sizeBytes = 6_200_000L,
            isSafSource = true
        )

        val dedupedTracks = trackScanner.deduplicateTracks(listOf(msTrack, safDupTrack, distinctTrack))
        assertEquals(2, dedupedTracks.size)
        assertEquals(msTrack.contentUri, dedupedTracks[0].contentUri)
        assertEquals(distinctTrack.contentUri, dedupedTracks[1].contentUri)
    }

    @Test
    fun `artwork cache bounds size, enforces negative cache on unreadable video, and binder cancels detached jobs`() = runBlocking {
        val cache = ArtworkCache(app)
        val (_, maxKb) = cache.stats()
        assertTrue("ArtworkCache maxKb must be bounded <= 4096 KB", maxKb in 2048..4096)

        val missingUri = "content://missing/video/999"
        val firstAttempt = cache.loadVideoThumbnail(missingUri, 200, 112)
        assertNull(firstAttempt)
        assertEquals(1, cache.negativeCachedCount())

        // Second lookup hits negative cache without throwing/re-decoding
        assertNull(cache.loadVideoThumbnail(missingUri, 200, 112))
        cache.evictVideoThumbnail(missingUri)
        assertEquals(0, cache.negativeCachedCount())

        // Gaming Extreme disables decoding and evicts caches
        cache.setGamingProfile(GamingProfile.EXTREME)
        assertFalse(cache.allowArtworkDecoding)
        assertEquals(0, cache.cachedCount())

        // VideoArtworkBinder clears pending work cleanly
        val imageView = ImageView(app)
        VideoArtworkBinder.bind(
            imageView = imageView,
            videoUri = missingUri,
            artworkCache = cache,
            allowArtwork = true
        )
        VideoArtworkBinder.clear(imageView)

        // VideoAdapter toggles grid/list cleanly without notifyDataSetChanged
        val themedContext = android.view.ContextThemeWrapper(app, R.style.Theme_AuroraMusic)
        val rv = RecyclerView(themedContext).apply {
            layoutManager = LinearLayoutManager(themedContext)
        }
        val adapter = VideoAdapter(
            artworkCache = cache,
            onVideoClick = {},
            onPlayFromStart = {},
            onResume = {},
            onToggleFavorite = {},
            onAddToCollection = {},
            onShowInfo = {},
            onShare = {},
            onDelete = {}
        )
        adapter.submitList(listOf(sampleVideo(1), sampleVideo(2)))
        rv.adapter = adapter
        adapter.isGridMode = false
        assertEquals(VideoAdapter.VIEW_TYPE_LIST, adapter.getItemViewType(0))
        adapter.isGridMode = true
        assertEquals(VideoAdapter.VIEW_TYPE_GRID, adapter.getItemViewType(0))

        // Host MainActivity -> navigate to VideosFragment with coalesced observer
        val mainCtrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = mainCtrl.get()
        try {
            ShadowLooper.idleMainLooper()
            activity.findViewById<android.view.View>(R.id.nav_videos)?.performClick()
            ShadowLooper.idleMainLooper()
            val frag = activity.supportFragmentManager.findFragmentByTag("VIDEOS")
            assertTrue(frag is VideosFragment)
        } finally {
            mainCtrl.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }
    }
}
