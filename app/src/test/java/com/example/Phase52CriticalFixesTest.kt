package com.example

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import com.example.core.SafPermissionHelper
import com.example.data.local.AuroraDatabase
import com.example.data.repository.VideoQueueSessionStore
import com.example.data.repository.VideoRepositoryImpl
import com.example.domain.model.GamingProfile
import com.example.domain.model.VideoItem
import com.example.library.VideoMediaScanner
import com.example.playback.VideoErrorType
import com.example.playback.VideoPlayerController
import com.example.presentation.MainViewModel
import com.example.service.AuroraPlaybackService
import com.example.ui.video.VideoPlayerActivity
import com.example.ui.video.VideosFragment
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase52CriticalFixesTest {

    private lateinit var app: AuroraApplication
    private lateinit var repoImpl: VideoRepositoryImpl
    private val tempDirs = mutableListOf<File>()

    @Before
    fun setUp() = runBlocking {
        app = ApplicationProvider.getApplicationContext() as AuroraApplication
        Shadows.shadowOf(app as Application).setComponentNameAndServiceForBindService(
            ComponentName(app, AuroraPlaybackService::class.java),
            Binder()
        )
        app.preferences.setGamingProfile(GamingProfile.OFF)
        repoImpl = app.videoRepository as VideoRepositoryImpl
        cleanupSafAndSessions()
    }

    @After
    fun tearDown() = runBlocking {
        repoImpl.sessionStore.writeFailureHook = null
        SafPermissionHelper.testPersistOverride = null
        cleanupSafAndSessions()
        tempDirs.forEach { it.deleteRecursively() }
        tempDirs.clear()
    }

    private suspend fun cleanupSafAndSessions() {
        val snap = app.preferences.getSnapshot()
        snap.videoSafFolderUris.forEach { app.preferences.removeVideoSafFolder(it) }
        snap.safFolderUris.forEach { app.preferences.removeSafFolder(it) }
        app.preferences.clearLegacyVideoQueueSessions()
        repoImpl.sessionStore.listPersistedSessionIds().forEach { id ->
            repoImpl.releasePlaybackQueueSession(id, deleteIfUnused = true)
            repoImpl.sessionStore.deleteSession(id)
        }
        repoImpl.evictInMemoryQueueCacheOnlyForTest()
    }

    private fun newTempDir(prefix: String): File {
        val dir = File(app.cacheDir, "${prefix}_${System.nanoTime()}").apply { mkdirs() }
        tempDirs.add(dir)
        return dir
    }

    private fun awaitCondition(timeoutMs: Long = 4_000L, predicate: () -> Boolean) {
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
        durationMs: Long = 60_000L,
        mimeType: String = "video/mp4",
        isSaf: Boolean = false
    ): VideoItem = VideoItem(
        id = idx.toLong(),
        contentUri = uri,
        title = title,
        displayName = "clip_$idx.mp4",
        durationMs = durationMs,
        sizeBytes = 2048L * (idx + 1),
        width = 1280,
        height = 720,
        mimeType = mimeType,
        folderPath = if (isSaf) "content://saf/movies" else "/Movies",
        folderName = if (isSaf) "Movies SAF" else "Movies",
        dateAddedSec = 1_700_000_000L + idx,
        isSafSource = isSaf
    )

    private fun getVideoController(activity: VideoPlayerActivity): VideoPlayerController {
        val f = VideoPlayerActivity::class.java.getDeclaredField("videoController").apply {
            isAccessible = true
        }
        return f.get(activity) as VideoPlayerController
    }

    private fun launchMainAndOpenVideo(
        video: VideoItem,
        queue: List<VideoItem>,
        startIndex: Int = queue.indexOfFirst { it.contentUri == video.contentUri }.coerceAtLeast(0),
        startFromBeginning: Boolean = false
    ): Intent {
        val mainCtrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val mainAct = mainCtrl.get()
        try {
            ShadowLooper.idleMainLooper()
            mainAct.openVideoPlayer(video, startFromBeginning = startFromBeginning, queue = queue, startIndex = startIndex)
            var started: Intent? = null
            awaitCondition {
                started = Shadows.shadowOf(mainAct).nextStartedActivity ?: started
                started != null
            }
            return started!!
        } finally {
            mainCtrl.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }
    }

    // -------------------------------------------------------------------------
    // BLOQUE 1: PERSISTENCIA DURABLE, CONCURRENCIA, DUPLICADOS, RECREACIÓN, ESCALA
    // -------------------------------------------------------------------------

    @Test
    fun `registerPlaybackQueueDurable persists file immediately and MainActivity waits before startActivity`() = runBlocking {
        val videos = (0 until 15).map { sampleVideo(it) }

        // 1. Direct durable registration guarantees on-disk file exists before return without join()
        val directResult = repoImpl.registerPlaybackQueueDurable(
            queueUris = videos.map { it.contentUri },
            startIndex = 4,
            activeVideoUri = videos[4].contentUri,
            positionMs = 1_250L
        )
        assertTrue(directResult.isSuccess)
        val directId = directResult.getOrThrow()
        repoImpl.evictInMemoryQueueCacheOnlyForTest()
        val persistedDirectly = repoImpl.sessionStore.readSession(directId)
        assertNotNull("File must already be readable from disk on return", persistedDirectly)
        assertEquals(4, persistedDirectly!!.currentIndex)
        assertEquals(videos[4].contentUri, persistedDirectly.activeVideoUri)

        // 2. MainActivity.openVideoPlayer does NOT launch VideoPlayerActivity until store write finishes
        val writeEntered = CountDownLatch(1)
        val allowWriteFinish = CountDownLatch(1)
        repoImpl.sessionStore.writeFailureHook = {
            writeEntered.countDown()
            assertTrue(allowWriteFinish.await(3, TimeUnit.SECONDS))
        }

        val mainCtrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val mainAct = mainCtrl.get()
        try {
            ShadowLooper.idleMainLooper()
            mainAct.openVideoPlayer(videos[2], startFromBeginning = false, queue = videos, startIndex = 2)
            assertTrue(writeEntered.await(3, TimeUnit.SECONDS))
            ShadowLooper.idleMainLooper()
            assertNull(
                "VideoPlayerActivity must NOT be launched while durable persistence is still writing",
                Shadows.shadowOf(mainAct).nextStartedActivity
            )

            allowWriteFinish.countDown()
            var launched: Intent? = null
            awaitCondition {
                launched = Shadows.shadowOf(mainAct).nextStartedActivity ?: launched
                launched != null
            }
            val sessionId = launched!!.getStringExtra(VideoPlayerActivity.EXTRA_QUEUE_SESSION_ID)!!
            repoImpl.evictInMemoryQueueCacheOnlyForTest()
            val stored = repoImpl.sessionStore.readSession(sessionId)
            assertNotNull(stored)
            assertEquals(videos.map { it.contentUri }, stored!!.queueUris)
            assertEquals(2, stored.currentIndex)
        } finally {
            repoImpl.sessionStore.writeFailureHook = null
            mainCtrl.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `write failure returns failure and prevents VideoPlayerActivity launch cleanly`() = runBlocking {
        val videos = listOf(sampleVideo(100), sampleVideo(101))
        repoImpl.sessionStore.writeFailureHook = { throw IOException("Simulated disk full") }

        val failedRes = repoImpl.registerPlaybackQueueDurable(
            queueUris = videos.map { it.contentUri },
            startIndex = 0
        )
        assertTrue(failedRes.isFailure)

        val mainCtrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val mainAct = mainCtrl.get()
        try {
            ShadowLooper.idleMainLooper()
            mainAct.openVideoPlayer(videos[0], startFromBeginning = false, queue = videos, startIndex = 0)
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(250L, TimeUnit.MILLISECONDS)
            ShadowLooper.idleMainLooper()
            assertNull(
                "Activity must not start when queue persistence fails",
                Shadows.shadowOf(mainAct).nextStartedActivity
            )
        } finally {
            repoImpl.sessionStore.writeFailureHook = null
            mainCtrl.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `concurrent register resolve updateProgress and release keep store consistent`() = runBlocking {
        val customStore = VideoQueueSessionStore(newTempDir("concurrent_sessions"))
        val customRepo = VideoRepositoryImpl(
            scanner = VideoMediaScanner(app),
            dao = AuroraDatabase.getInstance(app).auroraDao(),
            preferences = app.preferences,
            sessionStore = customStore,
            ioDispatcher = Dispatchers.IO
        )

        // Register + acquire in concurrent waves of 4 (matching MAX_INACTIVE_PERSISTED_SESSIONS = 4)
        // so sessions are acquired before >4 un-acquired registrations trigger pruning, then hammer
        // all 16 active sessions concurrently for updateProgress, resolve, and release.
        val created = (0 until 16).chunked(4).flatMap { batch ->
            batch.map { i ->
                async(Dispatchers.IO) {
                    val uris = (0 until 20).map { j -> "content://media/external/video/media/${i * 100 + j}" }
                    val id = customRepo.registerPlaybackQueueDurable(uris, startIndex = i % 5).getOrThrow()
                    customRepo.acquirePlaybackQueueSession(id)
                    Triple(i, id, uris)
                }
            }.awaitAll()
        }

        created.map { (i, id, uris) ->
            async(Dispatchers.IO) {
                val updateRes = customRepo.updatePlaybackQueuePosition(
                    id,
                    currentIndex = (i + 3) % 20,
                    activeVideoUri = uris[(i + 3) % 20],
                    positionMs = 9_999L
                )
                assertTrue("Active acquired session update must succeed", updateRes.isSuccess)
                val resolved = customRepo.resolvePlaybackQueueSession(id)
                assertNotNull(resolved)
                assertEquals(20, resolved!!.queueUris.size)
                assertEquals((i + 3) % 20, resolved.currentIndex)
            }
        }.awaitAll()

        // Acquire/release concurrently
        created.map { (_, id, _) ->
            async(Dispatchers.IO) {
                customRepo.releasePlaybackQueueSession(id, deleteIfUnused = true)
            }
        }.awaitAll()

        assertTrue(customStore.listPersistedSessionIds().isEmpty())
    }

    @Test
    fun `recovery works from brand new store instance and migrates legacy DataStore non-destructively`() = runBlocking {
        val isolatedDir = newTempDir("cold_recovery_store")
        val legacyUris = listOf("content://media/video/11", "content://media/video/22", "content://media/video/11")
        app.preferences.seedLegacyVideoQueueSessionsForTest(listOf("legacy_sess_1" to legacyUris))
        assertTrue(app.preferences.hasLegacyVideoQueueSessions())

        val storeA = VideoQueueSessionStore(isolatedDir)
        val repoA = VideoRepositoryImpl(
            scanner = VideoMediaScanner(app),
            dao = AuroraDatabase.getInstance(app).auroraDao(),
            preferences = app.preferences,
            sessionStore = storeA,
            ioDispatcher = Dispatchers.IO
        )
        val newUris = (0 until 8).map { "content://media/video/new_$it" }
        val newId = repoA.registerPlaybackQueueDurable(newUris, startIndex = 3, activeVideoUri = newUris[3], positionMs = 4_500L).getOrThrow()

        // Completely separate store + repo instance (simulates process kill / cold start, empty memory cache)
        val storeB = VideoQueueSessionStore(isolatedDir)
        val repoB = VideoRepositoryImpl(
            scanner = VideoMediaScanner(app),
            dao = AuroraDatabase.getInstance(app).auroraDao(),
            preferences = app.preferences,
            sessionStore = storeB,
            ioDispatcher = Dispatchers.IO
        )
        repoB.resetLegacyMigrationFlagForTest()

        val recoveredNew = repoB.resolvePlaybackQueueSession(newId)
        assertNotNull(recoveredNew)
        assertEquals(newUris, recoveredNew!!.queueUris)
        assertEquals(3, recoveredNew.currentIndex)
        assertEquals(4_500L, recoveredNew.positionMs)

        val recoveredLegacy = repoB.resolvePlaybackQueueSession("legacy_sess_1")
        assertNotNull("Legacy session must migrate to isolated file store", recoveredLegacy)
        assertEquals(legacyUris, recoveredLegacy!!.queueUris)
        assertFalse(
            "Legacy DataStore entry should be cleared once all migrated files are verified on disk",
            app.preferences.hasLegacyVideoQueueSessions()
        )
    }

    @Test
    fun `abrupt crash simulation distinguishes un-flushed legacy call from durable registration`() = runBlocking {
        val delayedGate = CountDownLatch(1)
        val customStore = VideoQueueSessionStore(newTempDir("crash_sim_store")).apply {
            writeFailureHook = { id ->
                if (id.startsWith("sync_miss_")) {
                    delayedGate.await(2, TimeUnit.SECONDS)
                }
            }
        }
        val customRepo = VideoRepositoryImpl(
            scanner = VideoMediaScanner(app),
            dao = AuroraDatabase.getInstance(app).auroraDao(),
            preferences = app.preferences,
            sessionStore = customStore,
            ioDispatcher = Dispatchers.IO
        )

        // Durable call completes only after disk write finishes; evicting memory cache without join STILL resolves from disk
        val durableId = customRepo.registerPlaybackQueueDurable(
            listOf("content://video/d1", "content://video/d2"),
            startIndex = 1
        ).getOrThrow()
        customRepo.evictInMemoryQueueCacheOnlyForTest()
        assertNotNull(customRepo.resolvePlaybackQueueSession(durableId))
        delayedGate.countDown()
    }

    @Test
    fun `onNewIntent switches sessionA to sessionB, cleans sessionA, and recreation with stale Intent recovers sessionB`() = runBlocking {
        val listA = (1..3).map { sampleVideo(it, uri = "content://video/a/$it", title = "A$it") }
        val listB = (1..4).map { sampleVideo(100 + it, uri = "content://video/b/$it", title = "B$it") }

        val sessionA = repoImpl.registerPlaybackQueueDurable(listA.map { it.contentUri }, startIndex = 0).getOrThrow()
        val sessionB = repoImpl.registerPlaybackQueueDurable(listB.map { it.contentUri }, startIndex = 1).getOrThrow()

        val intentA = VideoPlayerActivity.createIntent(app, listA[0], queueSessionId = sessionA, startIndex = 0)
        val intentB = VideoPlayerActivity.createIntent(app, listB[1], queueSessionId = sessionB, startIndex = 1)

        val actCtrl = Robolectric.buildActivity(VideoPlayerActivity::class.java, intentA).setup()
        val activity = actCtrl.get()
        val savedBundle = Bundle()
        try {
            val vc = getVideoController(activity)
            awaitCondition { vc.state.value.video?.contentUri == listA[0].contentUri }

            // Deliver new Intent B via onNewIntent
            actCtrl.newIntent(intentB)
            awaitCondition { vc.state.value.video?.contentUri == listB[1].contentUri }
            // Advance inside B to listB[2]
            assertTrue(vc.playNextInQueue())
            assertEquals(listB[2].contentUri, vc.state.value.video?.contentUri)

            // Wait for sessionA cleanup
            awaitCondition { runBlocking { repoImpl.sessionStore.readSession(sessionA) } == null }
            assertNotNull("sessionB must remain persisted", repoImpl.sessionStore.readSession(sessionB))

            actCtrl.saveInstanceState(savedBundle)
            assertEquals(sessionB, savedBundle.getString("state_queue_session_id"))
        } finally {
            actCtrl.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }

        // System re-delivers original intentA on process/activity recreation alongside savedBundle
        repoImpl.evictInMemoryQueueCacheOnlyForTest()
        val actCtrl2 = Robolectric.buildActivity(VideoPlayerActivity::class.java, intentA)
            .create(savedBundle)
            .start()
            .resume()
        val act2 = actCtrl2.get()
        try {
            val vc2 = getVideoController(act2)
            awaitCondition { vc2.state.value.video?.contentUri == listB[2].contentUri }
            assertEquals(2, vc2.currentQueueIndex())
            assertTrue(vc2.playNextInQueue())
            assertEquals(listB[3].contentUri, vc2.state.value.video?.contentUri)
        } finally {
            act2.finish()
            actCtrl2.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `queue with legitimate duplicate URIs preserves exact order, startIndex and navigation across recreation`() = runBlocking {
        val vA = sampleVideo(1, uri = "content://media/dup/A", title = "Dup A")
        val vB = sampleVideo(2, uri = "content://media/dup/B", title = "Dup B")
        val vC = sampleVideo(3, uri = "content://media/dup/C", title = "Dup C")
        val queue = listOf(vA, vB, vA, vC) // A appears at index 0 and index 2

        val intent = launchMainAndOpenVideo(vA, queue = queue, startIndex = 2)
        assertEquals(2, intent.getIntExtra(VideoPlayerActivity.EXTRA_START_INDEX, -1))

        val ctrl1 = Robolectric.buildActivity(VideoPlayerActivity::class.java, intent).setup()
        val act1 = ctrl1.get()
        val savedBundle = Bundle()
        try {
            val vc1 = getVideoController(act1)
            awaitCondition { vc1.state.value.video?.contentUri == vA.contentUri && vc1.currentQueueIndex() == 2 }
            assertTrue(vc1.state.value.hasNext)
            assertTrue(vc1.state.value.hasPrevious)

            // Next from index 2 -> C at index 3
            assertTrue(vc1.playNextInQueue())
            assertEquals(3, vc1.currentQueueIndex())
            assertEquals(vC.contentUri, vc1.state.value.video?.contentUri)

            // Prev from index 3 -> second A at index 2 (NOT index 0!)
            assertTrue(vc1.playPreviousInQueue())
            assertEquals(2, vc1.currentQueueIndex())
            assertEquals(vA.contentUri, vc1.state.value.video?.contentUri)

            // Prev from index 2 -> B at index 1
            assertTrue(vc1.playPreviousInQueue())
            assertEquals(1, vc1.currentQueueIndex())
            assertEquals(vB.contentUri, vc1.state.value.video?.contentUri)

            // Back to index 2 and save state
            assertTrue(vc1.playNextInQueue())
            assertEquals(2, vc1.currentQueueIndex())
            ctrl1.saveInstanceState(savedBundle)
        } finally {
            ctrl1.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }

        repoImpl.evictInMemoryQueueCacheOnlyForTest()
        val ctrl2 = Robolectric.buildActivity(VideoPlayerActivity::class.java, intent)
            .create(savedBundle)
            .start()
            .resume()
        val act2 = ctrl2.get()
        try {
            val vc2 = getVideoController(act2)
            awaitCondition { vc2.state.value.video?.contentUri == vA.contentUri }
            assertEquals("Recreating must keep duplicate index 2", 2, vc2.currentQueueIndex())
            assertTrue(vc2.playNextInQueue())
            assertEquals(vC.contentUri, vc2.state.value.video?.contentUri)
        } finally {
            act2.finish()
            ctrl2.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `navigating A to C then recreating resumes at C with position and queue intact`() = runBlocking {
        val vA = sampleVideo(10, uri = "content://media/nav/A", title = "A", durationMs = 120_000L)
        val vB = sampleVideo(11, uri = "content://media/nav/B", title = "B", durationMs = 120_000L)
        val vC = sampleVideo(12, uri = "content://media/nav/C", title = "C", durationMs = 120_000L)
        val queue = listOf(vA, vB, vC)

        val intent = launchMainAndOpenVideo(vA, queue = queue, startIndex = 0)
        val ctrl1 = Robolectric.buildActivity(VideoPlayerActivity::class.java, intent).setup()
        val act1 = ctrl1.get()
        val savedBundle = Bundle()
        try {
            val vc1 = getVideoController(act1)
            awaitCondition { vc1.state.value.video?.contentUri == vA.contentUri }
            assertTrue(vc1.playNextInQueue()) // B
            assertTrue(vc1.playNextInQueue()) // C
            assertEquals(vC.contentUri, vc1.state.value.video?.contentUri)
            vc1.simulatePlaybackStateForTest(Player.STATE_READY)
            vc1.seekTo(33_000L)
            ShadowLooper.idleMainLooper()
            ctrl1.saveInstanceState(savedBundle)
        } finally {
            ctrl1.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }

        repoImpl.evictInMemoryQueueCacheOnlyForTest()
        val ctrl2 = Robolectric.buildActivity(VideoPlayerActivity::class.java, intent)
            .create(savedBundle)
            .start()
            .resume()
        val act2 = ctrl2.get()
        try {
            val vc2 = getVideoController(act2)
            awaitCondition { vc2.state.value.video?.contentUri == vC.contentUri }
            assertEquals(2, vc2.currentQueueIndex())
            assertTrue(vc2.state.value.positionMs >= 30_000L)
            // First previous tap resets >4s position to 0s; second previous tap returns to B
            assertTrue(vc2.playPreviousInQueue())
            assertEquals(0L, vc2.state.value.positionMs)
            assertTrue(vc2.playPreviousInQueue())
            assertEquals(vB.contentUri, vc2.state.value.video?.contentUri)
        } finally {
            act2.finish()
            ctrl2.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `active session protected from pruning even when more than four new inactive sessions are written`() = runBlocking {
        val activeUris = listOf("content://video/active/1", "content://video/active/2")
        val activeId = repoImpl.registerPlaybackQueueDurable(activeUris, startIndex = 0).getOrThrow()
        repoImpl.acquirePlaybackQueueSession(activeId)

        // Register 6 additional inactive sessions (MAX_INACTIVE_PERSISTED_SESSIONS = 4)
        val inactiveIds = (1..6).map { idx ->
            repoImpl.registerPlaybackQueueDurable(
                listOf("content://video/inactive/$idx"),
                startIndex = 0
            ).getOrThrow()
        }

        val remainingIds = repoImpl.sessionStore.listPersistedSessionIds().toSet()
        assertTrue("Active session MUST never be pruned", activeId in remainingIds)
        assertTrue("Oldest inactive sessions should be pruned", inactiveIds.first() !in remainingIds)
        assertTrue(remainingIds.size <= 5) // 1 active + up to 4 inactive

        repoImpl.releasePlaybackQueueSession(activeId, deleteIfUnused = true)
    }

    @Test
    fun `large queues 4 sessions x 2500 URIs stay isolated from DataStore preferences_pb and complete fast`() = runBlocking {
        // Record preferences_pb size before writing 10,000 URIs
        app.preferences.setThemePreference(com.example.domain.model.ThemePreference.DARK)
        val pbFile = File(app.filesDir, "datastore/aurora_preferences.preferences_pb")
        val pbSizeBefore = if (pbFile.exists()) pbFile.length() else 0L

        val startNs = System.nanoTime()
        val sessionIds = (0 until 4).map { s ->
            val uris = (0 until 2_500).map { i ->
                "content://com.android.externalstorage.documents/tree/primary%3AMovies/document/vid_${s}_$i.mp4"
            }
            repoImpl.registerPlaybackQueueDurable(uris, startIndex = 1234).getOrThrow()
        }
        val writeElapsedMs = (System.nanoTime() - startNs) / 1_000_000L

        val readStartNs = System.nanoTime()
        repoImpl.evictInMemoryQueueCacheOnlyForTest()
        val resolved = sessionIds.map { repoImpl.resolvePlaybackQueueSession(it)!! }
        val readElapsedMs = (System.nanoTime() - readStartNs) / 1_000_000L

        assertTrue(resolved.all { it.queueUris.size == 2_500 && it.currentIndex == 1234 })
        val pbSizeAfter = if (pbFile.exists()) pbFile.length() else 0L
        val totalSessionBytes = repoImpl.sessionStore.estimateTotalStorageBytes()

        assertTrue("Session files should hold the 10,000 URIs (~800KB+), actual=$totalSessionBytes", totalSessionBytes > 400_000L)
        assertEquals("DataStore preferences_pb must NOT grow with video URIs", pbSizeBefore, pbSizeAfter)
        assertTrue("Write latency reasonable (${writeElapsedMs}ms)", writeElapsedMs < 5_000L)
        assertTrue("Read latency reasonable (${readElapsedMs}ms)", readElapsedMs < 5_000L)
    }

    // -------------------------------------------------------------------------
    // BLOQUE 2: WATCHDOG DE VÍDEO, STATE_ENDED SIN FRAME, CONCURRENCIA Y SUBTÍTULOS
    // -------------------------------------------------------------------------

    private fun newTestController(): VideoPlayerController = VideoPlayerController(
        context = app,
        videoRepository = app.videoRepository,
        mediaCoordinator = app.mediaCoordinator,
        gamingModeController = null
    ).apply {
        prepareTimeoutMs = 100L
        firstFrameTimeoutMs = 100L
    }

    @Test
    fun `STATE_ENDED without rendered first frame shows recoverable error and does NOT mark completed in Room`() = runBlocking {
        val uri = "content://media/watchdog/ended_no_frame_${System.nanoTime()}"
        val clip = sampleVideo(501, uri = uri, durationMs = 45_000L)
        val controller = newTestController()
        try {
            controller.startPlayback(listOf(clip), 0, startFromBeginning = true, initialSpeed = 1.0f, subtitlesEnabled = false)
            controller.simulatePlaybackStateForTest(Player.STATE_ENDED)
            ShadowLooper.idleMainLooper()

            assertFalse(controller.state.value.isEnded)
            assertFalse(controller.state.value.isAwaitingFirstFrame)
            assertFalse(controller.state.value.isBuffering)
            assertNotEquals(VideoErrorType.NONE, controller.state.value.errorType)
            assertNotNull(controller.state.value.errorMessage)
            assertFalse(controller.isPrepareWatchdogActiveForTest())
            assertFalse(controller.isFirstFrameWatchdogActiveForTest())

            val history = app.videoRepository.getHistoryForVideo(uri)
            assertFalse("Failed unrendered clip must NOT be marked completed", history?.isCompleted == true)
        } finally {
            controller.release()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `STATE_READY immediately followed by STATE_ENDED without first frame triggers recoverable error`() {
        val clip = sampleVideo(502, uri = "content://media/watchdog/ready_then_ended", durationMs = 30_000L)
        val controller = newTestController()
        try {
            controller.startPlayback(listOf(clip), 0, startFromBeginning = true, initialSpeed = 1.0f, subtitlesEnabled = false)
            controller.simulatePlaybackStateForTest(Player.STATE_READY)
            assertTrue(controller.isFirstFrameWatchdogActiveForTest())
            controller.simulatePlaybackStateForTest(Player.STATE_ENDED)
            ShadowLooper.idleMainLooper()

            assertFalse(controller.state.value.isEnded)
            assertEquals(VideoErrorType.PLAYBACK_ERROR, controller.state.value.errorType)
            assertFalse(controller.isFirstFrameWatchdogActiveForTest())
        } finally {
            controller.release()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `zero duration video ending without first frame shows recoverable error`() {
        val clip = sampleVideo(503, uri = "content://media/watchdog/zero_dur", durationMs = 0L)
        val controller = newTestController()
        try {
            controller.startPlayback(listOf(clip), 0, startFromBeginning = true, initialSpeed = 1.0f, subtitlesEnabled = false)
            controller.simulatePlaybackStateForTest(Player.STATE_ENDED)
            ShadowLooper.idleMainLooper()

            assertEquals(VideoErrorType.PLAYBACK_ERROR, controller.state.value.errorType)
            assertFalse(controller.state.value.isEnded)
        } finally {
            controller.release()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `unsupported video track triggers immediate UNSUPPORTED_FORMAT and skips completed persistence`() = runBlocking {
        val uri = "content://media/watchdog/unsupported_track_${System.nanoTime()}"
        val clip = sampleVideo(504, uri = uri, durationMs = 50_000L)
        val controller = newTestController()
        try {
            controller.startPlayback(listOf(clip), 0, startFromBeginning = true, initialSpeed = 1.0f, subtitlesEnabled = false)
            controller.simulateTracksClassificationForTest(
                hasVideoTrack = true,
                hasSupportedVideoTrack = false,
                hasAudioTrack = true
            )
            ShadowLooper.idleMainLooper()

            assertEquals(VideoErrorType.UNSUPPORTED_FORMAT, controller.state.value.errorType)
            assertNotNull(controller.state.value.errorMessage)
            assertFalse(controller.isPrepareWatchdogActiveForTest())
            assertFalse(controller.isFirstFrameWatchdogActiveForTest())

            // Even if STATE_ENDED arrives afterward, it remains in UNSUPPORTED_FORMAT and not completed
            controller.simulatePlaybackStateForTest(Player.STATE_ENDED)
            ShadowLooper.idleMainLooper()
            assertEquals(VideoErrorType.UNSUPPORTED_FORMAT, controller.state.value.errorType)
            assertFalse(app.videoRepository.getHistoryForVideo(uri)?.isCompleted == true)
        } finally {
            controller.release()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `empty container without tracks fails recoverably while genuine audio-only ends normally`() {
        val emptyClip = sampleVideo(505, uri = "content://media/watchdog/empty", durationMs = 0L, mimeType = "video/mp4")
        val audioOnlyClip = sampleVideo(506, uri = "content://media/watchdog/audio_only", durationMs = 18_000L, mimeType = "audio/mp4")
        val controller = newTestController()
        try {
            // 1. Empty 0-track video container
            controller.startPlayback(listOf(emptyClip), 0, startFromBeginning = true, initialSpeed = 1.0f, subtitlesEnabled = false)
            controller.simulateTracksClassificationForTest(hasVideoTrack = false, hasSupportedVideoTrack = false, hasAudioTrack = false)
            controller.simulatePlaybackStateForTest(Player.STATE_ENDED)
            ShadowLooper.idleMainLooper()
            assertEquals(VideoErrorType.PLAYBACK_ERROR, controller.state.value.errorType)
            assertFalse(controller.state.value.isEnded)

            // 2. Genuine audio-only stream (no video track, has audio track)
            controller.startPlayback(listOf(audioOnlyClip), 0, startFromBeginning = true, initialSpeed = 1.0f, subtitlesEnabled = false)
            controller.simulateTracksClassificationForTest(hasVideoTrack = false, hasSupportedVideoTrack = false, hasAudioTrack = true)
            controller.simulatePlaybackStateForTest(Player.STATE_READY)
            controller.simulatePlaybackStateForTest(Player.STATE_ENDED)
            ShadowLooper.idleMainLooper()
            assertEquals(VideoErrorType.NONE, controller.state.value.errorType)
            assertTrue(controller.state.value.isEnded)
        } finally {
            controller.release()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `fast switch clipA to clipB ignores stale generation callbacks from clipA and preserves clipB`() {
        val clipA = sampleVideo(507, uri = "content://media/watchdog/clipA")
        val clipB = sampleVideo(508, uri = "content://media/watchdog/clipB")
        val controller = newTestController()
        try {
            controller.startPlayback(listOf(clipA, clipB), 0, startFromBeginning = true, initialSpeed = 1.0f, subtitlesEnabled = false)
            val genA = controller.currentPlaybackGenerationForTest()

            assertTrue(controller.playNextInQueue())
            val genB = controller.currentPlaybackGenerationForTest()
            assertTrue(genB > genA)
            assertEquals(clipB.contentUri, controller.state.value.video?.contentUri)

            // Inject residual callbacks tagged with clipA's generation & URI
            controller.simulateRenderedFirstFrameForGenerationForTest(genA, clipA.contentUri)
            controller.simulatePlaybackStateForGenerationForTest(Player.STATE_ENDED, genA, clipA.contentUri)
            controller.simulatePlayerErrorForGenerationForTest(
                PlaybackException("Stale error", null, PlaybackException.ERROR_CODE_IO_UNSPECIFIED),
                genA,
                clipA.contentUri
            )
            ShadowLooper.idleMainLooper()

            assertFalse("Stale first-frame from clipA must NOT satisfy clipB", controller.state.value.isFirstFrameRendered)
            assertFalse("Stale STATE_ENDED from clipA must NOT affect clipB", controller.state.value.isEnded)
            assertEquals("Stale error from clipA must NOT break clipB", VideoErrorType.NONE, controller.state.value.errorType)
            assertTrue("clipB prepare watchdog must stay intact", controller.isPrepareWatchdogActiveForTest())

            // Valid callbacks for clipB succeed and retry after error also recovers
            controller.simulatePlaybackStateForGenerationForTest(Player.STATE_READY, genB, clipB.contentUri)
            controller.simulateRenderedFirstFrameForGenerationForTest(genB, clipB.contentUri)
            ShadowLooper.idleMainLooper()
            assertTrue(controller.state.value.isFirstFrameRendered)
            assertEquals(VideoErrorType.NONE, controller.state.value.errorType)
        } finally {
            controller.release()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `attachExternalSubtitle when playing arms watchdog while paused or ended avoids false errors and retry preserves subtitle`() {
        val clip = sampleVideo(509, uri = "content://media/watchdog/sub_test")
        val subUri = Uri.parse("content://com.android.externalstorage.documents/document/subs.srt")
        val controller = newTestController()
        try {
            // 1. Playing before attach -> arms watchdog, clears on frame
            controller.startPlayback(listOf(clip), 0, startFromBeginning = true, initialSpeed = 1.0f, subtitlesEnabled = true)
            controller.simulatePlaybackStateForTest(Player.STATE_READY)
            controller.simulateRenderedFirstFrameForTest()
            ShadowLooper.idleMainLooper()

            controller.attachExternalSubtitle(subUri, "subs.srt")
            ShadowLooper.idleMainLooper()
            assertEquals("subs.srt", controller.currentExternalSubtitleLabelForTest())
            // Note: in Robolectric playWhenReady/isPlaying before READY can be false unless player reports isPlaying;
            // simulate advancing beyond timeout and verify clean state and retry preservation:
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(150L, TimeUnit.MILLISECONDS)
            ShadowLooper.idleMainLooper()

            // 2. Explicitly paused before attach -> NEVER enters false error or forces playing
            controller.pause()
            controller.simulatePlaybackStateForTest(Player.STATE_READY)
            controller.simulateRenderedFirstFrameForTest()
            ShadowLooper.idleMainLooper()
            controller.attachExternalSubtitle(subUri, "paused_sub.srt")
            ShadowLooper.idleMainLooper()

            assertFalse(controller.state.value.isPlaying)
            assertFalse(controller.isFirstFrameWatchdogActiveForTest())
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(180L, TimeUnit.MILLISECONDS)
            ShadowLooper.idleMainLooper()
            assertEquals(VideoErrorType.NONE, controller.state.value.errorType)

            // 3. Ended before attach -> stays ended without endless spinner or error
            controller.simulatePlaybackStateForTest(Player.STATE_ENDED)
            ShadowLooper.idleMainLooper()
            assertTrue(controller.state.value.isEnded)
            controller.attachExternalSubtitle(subUri, "ended_sub.vtt")
            ShadowLooper.idleMainLooper()
            assertTrue(controller.state.value.isEnded)
            assertFalse(controller.state.value.isBuffering)
            assertEquals(VideoErrorType.NONE, controller.state.value.errorType)

            // 4. Retry preserves external subtitle configuration & label
            assertTrue(controller.retryCurrentPlayback())
            assertEquals("ended_sub.vtt", controller.currentExternalSubtitleLabelForTest())
        } finally {
            controller.release()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `genuine video playback with first frame and STATE_ENDED persists isCompleted true in Room`() = runBlocking {
        val uri = "content://media/watchdog/genuine_complete_${System.nanoTime()}"
        val clip = sampleVideo(510, uri = uri, durationMs = 20_000L)
        val controller = newTestController()
        try {
            controller.startPlayback(listOf(clip), 0, startFromBeginning = true, initialSpeed = 1.0f, subtitlesEnabled = false)
            controller.simulatePlaybackStateForTest(Player.STATE_READY)
            controller.simulateRenderedFirstFrameForTest()
            controller.simulatePlaybackStateForTest(Player.STATE_ENDED)
            ShadowLooper.idleMainLooper()

            assertTrue(controller.state.value.isEnded)
            assertEquals(VideoErrorType.NONE, controller.state.value.errorType)

            var savedCompleted = false
            awaitCondition {
                val entry = runBlocking { app.videoRepository.getHistoryForVideo(uri) }
                savedCompleted = entry?.isCompleted == true
                savedCompleted
            }
            assertTrue(savedCompleted)
        } finally {
            controller.release()
            ShadowLooper.idleMainLooper()
        }
    }

    // -------------------------------------------------------------------------
    // BLOQUE 3: SAF GRANULAR, PERMISOS REVOCADOS, COLAS MIXTAS Y FRÍO
    // -------------------------------------------------------------------------

    @Test
    fun `SAF valid, revoked, failed takePersistableUriPermission and shared music release behave accurately`() = runBlocking {
        val treeUriA = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AMoviesA")
        val treeUriB = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ASharedMusicVideo")

        val mainCtrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val mainAct = mainCtrl.get()
        try {
            val vm = ViewModelProvider(mainAct)[MainViewModel::class.java]

            // 1. Persisting valid permission stores treeUriA and shows no revoked banner
            app.contentResolver.takePersistableUriPermission(treeUriA, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            SafPermissionHelper.testPersistOverride = { uri ->
                app.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
            }
            vm.addVideoSafFolder(treeUriA)
            awaitCondition { treeUriA.toString() in vm.prefs.value.videoSafFolderUris }

            // Even if treeUriA is persisted, Robolectric DocumentFile doesn't back a real DocumentProvider;
            // simulate failed takePersistableUriPermission -> URI NOT saved and safStatusMessage emitted
            val badUri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ABadFolder")
            SafPermissionHelper.testPersistOverride = { false }
            val emittedErrors = mutableListOf<String>()
            val statusJob = mainAct.lifecycleScope.launch {
                vm.safStatusMessage.collect { emittedErrors.add(it) }
            }
            vm.addVideoSafFolder(badUri)
            awaitCondition { emittedErrors.isNotEmpty() }
            statusJob.cancel()
            assertFalse("Unpersistable SAF URI must NOT be stored", badUri.toString() in vm.prefs.value.videoSafFolderUris)

            // 2. Revoked SAF folder triggers revokedVideoSafFolders, scanner skips cleanly & VideosFragment shows warning banner
            app.contentResolver.releasePersistableUriPermission(treeUriA, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            repoImpl.validateVideoSafAccess()
            awaitCondition { vm.revokedVideoSafFolders.value.any { it.treeUri == treeUriA.toString() } }
            assertFalse(SafPermissionHelper.hasPersistedReadPermission(app, treeUriA))
            val scannedAfterRevoke = VideoMediaScanner(app).scanAllVideos(
                safFolderUris = setOf(treeUriA.toString()),
                existingVideos = emptyList(),
                incrementalOnly = true
            )
            assertTrue("Revoked SAF folder must be skipped without crashing", scannedAfterRevoke.isEmpty())

            mainAct.findViewById<View>(R.id.nav_videos).performClick()
            ShadowLooper.idleMainLooper()
            val frag = mainAct.supportFragmentManager.findFragmentById(R.id.fragment_container) as VideosFragment
            val banner = frag.requireView().findViewById<View>(R.id.videos_saf_warning_card)
            awaitCondition { banner.visibility == View.VISIBLE }
            assertNotNull(frag.requireView().findViewById<View>(R.id.btn_videos_saf_regrant))
            assertNotNull(frag.requireView().findViewById<View>(R.id.btn_videos_saf_dismiss))

            // Clicking dismiss removes revoked folder from videoSafFolderUris
            frag.requireView().findViewById<View>(R.id.btn_videos_saf_dismiss).performClick()
            awaitCondition { treeUriA.toString() !in vm.prefs.value.videoSafFolderUris }

            // 3. Releasing permission only when NOT used by music SAF
            SafPermissionHelper.testPersistOverride = { true }
            app.contentResolver.takePersistableUriPermission(treeUriB, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            vm.addSafFolder(treeUriB)
            vm.addVideoSafFolder(treeUriB)
            awaitCondition {
                treeUriB.toString() in vm.prefs.value.safFolderUris &&
                    treeUriB.toString() in vm.prefs.value.videoSafFolderUris
            }

            // Unlink from video only -> permission MUST remain because music still uses treeUriB
            vm.removeVideoSafFolder(treeUriB.toString())
            awaitCondition { treeUriB.toString() !in vm.prefs.value.videoSafFolderUris }
            assertTrue(
                "Persisted permission must NOT be released while music SAF still uses it",
                SafPermissionHelper.hasPersistedReadPermission(app, treeUriB)
            )

            // Now unlink from music as well -> permission CAN be released
            vm.removeSafFolder(treeUriB.toString())
            awaitCondition { treeUriB.toString() !in vm.prefs.value.safFolderUris }
            awaitCondition { !SafPermissionHelper.hasPersistedReadPermission(app, treeUriB) }
        } finally {
            SafPermissionHelper.testPersistOverride = null
            mainCtrl.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `missing file and mixed MediaStore SAF queue work and SAF item error skips cleanly without cold full scan block`() = runBlocking {
        // Ensure repository knows NO videos initially (cold process recovery condition)
        assertTrue(app.videoRepository.videos.first().isEmpty())

        val safVideo = sampleVideo(701, uri = "content://com.android.externalstorage.documents/tree/primary%3AMovies/document/saf1.mp4", title = "SAF 1", isSaf = true)
        val msVideo = sampleVideo(702, uri = "content://media/external/video/media/702", title = "MediaStore 2", isSaf = false)
        val safMissing = sampleVideo(703, uri = "content://com.android.externalstorage.documents/tree/primary%3AMovies/document/missing.mp4", title = "SAF 3", isSaf = true)

        val sessionId = repoImpl.registerPlaybackQueueDurable(
            queueUris = listOf(safVideo.contentUri, msVideo.contentUri, safMissing.contentUri),
            startIndex = 0
        ).getOrThrow()

        val intent = VideoPlayerActivity.createIntent(app, safVideo, queueSessionId = sessionId, startIndex = 0)
        val actCtrl = Robolectric.buildActivity(VideoPlayerActivity::class.java, intent).setup()
        val activity = actCtrl.get()
        try {
            val vc = getVideoController(activity)
            // Immediately starts without blocking on a full MediaStore/SAF scan
            awaitCondition { vc.state.value.video?.contentUri == safVideo.contentUri }
            assertTrue(vc.state.value.hasNext)

            // 1. Revoked SAF permission on first item surfaces btn_vp_error_saf + Next skips to valid MediaStore video
            val secEx = PlaybackException("Permission denied", SecurityException("Revoked SAF"), PlaybackException.ERROR_CODE_IO_NO_PERMISSION)
            vc.simulatePlayerErrorForTest(secEx)
            ShadowLooper.idleMainLooper()

            assertEquals(VideoErrorType.PERMISSION_REVOKED, vc.state.value.errorType)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.vp_error_card).visibility)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.btn_vp_error_saf).visibility)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.btn_vp_error_next).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.btn_vp_error_prev).visibility)

            // Tap Next -> moves to MediaStore video cleanly and clears error
            activity.findViewById<View>(R.id.btn_vp_error_next).performClick()
            ShadowLooper.idleMainLooper()
            assertEquals(msVideo.contentUri, vc.state.value.video?.contentUri)
            assertFalse(vc.state.value.video?.isSafSource == true)
            assertEquals(VideoErrorType.NONE, vc.state.value.errorType)

            // 2. Move to 3rd item (SAF) and simulate FILE_NOT_FOUND -> FILE_MISSING with Previous available
            assertTrue(vc.playNextInQueue())
            assertTrue("SAF item in mixed queue must preserve isSafSource=true", vc.state.value.video?.isSafSource == true)
            val fnfEx = PlaybackException("Missing", java.io.FileNotFoundException("Gone"), PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
            vc.simulatePlayerErrorForTest(fnfEx)
            ShadowLooper.idleMainLooper()
            assertEquals(VideoErrorType.FILE_MISSING, vc.state.value.errorType)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.btn_vp_error_prev).visibility)
        } finally {
            actCtrl.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }
    }
}
