package com.example

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.os.Binder
import android.os.Looper
import androidx.core.net.toUri
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.test.core.app.ApplicationProvider
import com.example.core.SafPermissionHelper
import com.example.core.SafRegrantOutcome
import com.example.core.SafSourceOrigin
import com.example.data.local.AuroraDatabase
import com.example.data.repository.VideoQueueSessionStore
import com.example.data.repository.VideoRepositoryImpl
import com.example.domain.model.GamingProfile
import com.example.domain.model.VideoItem
import com.example.domain.repository.VideoQueueSessionData
import com.example.library.VideoMediaScanner
import com.example.playback.VideoErrorType
import com.example.playback.VideoPlayerController
import com.example.presentation.MainViewModel
import com.example.service.AuroraPlaybackService
import com.example.ui.video.VideoPlayerActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase53FinalFixesTest {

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
        repoImpl.sessionStore.forcePreOreoReplaceForTest = false
        repoImpl.sessionStore.renameStepOverrideForTest = null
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
        durationMs: Long = 90_000L,
        folderPath: String = "/Movies",
        isSaf: Boolean = false
    ): VideoItem = VideoItem(
        id = idx.toLong(),
        contentUri = uri,
        title = title,
        displayName = "clip_$idx.mp4",
        durationMs = durationMs,
        sizeBytes = 4096L * (idx + 1),
        width = 1280,
        height = 720,
        mimeType = "video/mp4",
        folderPath = folderPath,
        folderName = if (isSaf) "SAF Folder" else "Movies",
        dateAddedSec = 1_700_000_000L + idx,
        isSafSource = isSaf
    )

    private fun newTestController(): VideoPlayerController = VideoPlayerController(
        context = app,
        videoRepository = app.videoRepository,
        mediaCoordinator = app.mediaCoordinator,
        gamingModeController = null
    ).apply {
        prepareTimeoutMs = 120L
        firstFrameTimeoutMs = 120L
    }

    // -------------------------------------------------------------------------
    // CORRECCIÓN 1: SUBTÍTULOS DURANTE BUFFERING (VideoPlayerController)
    // -------------------------------------------------------------------------

    @Test
    fun `attachExternalSubtitle during STATE_BUFFERING with playWhenReady true preserves play intent and position`() {
        val clip = sampleVideo(1, uri = "content://media/external/video/media/101")
        val subUri = "content://com.android.externalstorage.documents/document/subs_buffering.srt".toUri()
        val controller = newTestController()
        try {
            controller.startPlayback(listOf(clip), 0, startFromBeginning = true, initialSpeed = 1.0f, subtitlesEnabled = true)
            controller.simulatePlaybackStateForTest(Player.STATE_BUFFERING)
            controller.seekTo(12_500L)
            ShadowLooper.idleMainLooper()

            val player = controller.exoPlayer!!
            assertTrue("ExoPlayer should keep playWhenReady during buffering", player.playWhenReady)
            assertFalse("ExoPlayer.isPlaying is false while buffering", player.isPlaying)

            controller.attachExternalSubtitle(subUri, "subs_buffering.srt")
            ShadowLooper.idleMainLooper()

            assertTrue("Play intent must remain active after attaching subtitle during buffering", player.playWhenReady)
            assertTrue(controller.state.value.subtitlesEnabled)
            assertTrue(controller.state.value.isBuffering)
            assertTrue(controller.state.value.isAwaitingFirstFrame)
            assertTrue(controller.isPrepareWatchdogActiveForTest())
            assertTrue(controller.hasExternalSubtitleConfigForTest())
            assertEquals("subs_buffering.srt", controller.currentExternalSubtitleLabelForTest())
            assertTrue(controller.state.value.positionMs >= 12_500L)
            assertEquals(VideoErrorType.NONE, controller.state.value.errorType)
        } finally {
            controller.release()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `attachExternalSubtitle after manual pause keeps paused without arming watchdogs`() {
        val clip = sampleVideo(2, uri = "content://media/external/video/media/102")
        val subUri = "content://com.android.externalstorage.documents/document/subs_paused.vtt".toUri()
        val controller = newTestController()
        try {
            controller.startPlayback(listOf(clip), 0, startFromBeginning = true, initialSpeed = 1.0f, subtitlesEnabled = true)
            controller.simulatePlaybackStateForTest(Player.STATE_READY)
            controller.simulateRenderedFirstFrameForTest()
            controller.pause()
            ShadowLooper.idleMainLooper()

            controller.attachExternalSubtitle(subUri, "subs_paused.vtt")
            ShadowLooper.idleMainLooper()

            assertFalse(controller.exoPlayer!!.playWhenReady)
            assertFalse(controller.state.value.isPlaying)
            assertFalse(controller.state.value.isBuffering)
            assertFalse(controller.state.value.isAwaitingFirstFrame)
            assertFalse(controller.isPrepareWatchdogActiveForTest())
            assertFalse(controller.isFirstFrameWatchdogActiveForTest())

            Shadows.shadowOf(Looper.getMainLooper()).idleFor(200L, TimeUnit.MILLISECONDS)
            ShadowLooper.idleMainLooper()
            assertEquals(VideoErrorType.NONE, controller.state.value.errorType)
        } finally {
            controller.release()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `attachExternalSubtitle while playing and at STATE_ENDED behave consistently and retry keeps subtitle`() {
        val clip = sampleVideo(3, uri = "content://media/external/video/media/103")
        val subUri = "content://com.android.externalstorage.documents/document/subs_live.ass".toUri()
        val controller = newTestController()
        try {
            controller.startPlayback(listOf(clip), 0, startFromBeginning = true, initialSpeed = 1.0f, subtitlesEnabled = true)
            controller.simulatePlaybackStateForTest(Player.STATE_READY)
            controller.simulateRenderedFirstFrameForTest()
            controller.dispatchAnalyticsIsPlayingForTest(
                controller.createEventTimeForVideoGenerationForTest(clip, controller.currentPlaybackGenerationForTest()),
                true
            )
            ShadowLooper.idleMainLooper()

            controller.attachExternalSubtitle(subUri, "subs_live.ass")
            ShadowLooper.idleMainLooper()
            assertTrue(controller.exoPlayer!!.playWhenReady)
            assertTrue(controller.isPrepareWatchdogActiveForTest())
            assertEquals("subs_live.ass", controller.state.value.diagnostics?.externalSubtitleName)

            // Transition to rendered frame -> then STATE_ENDED (playWhenReady in ExoPlayer may remain true)
            controller.simulatePlaybackStateForTest(Player.STATE_READY)
            controller.simulateRenderedFirstFrameForTest()
            controller.simulatePlaybackStateForTest(Player.STATE_ENDED)
            ShadowLooper.idleMainLooper()
            assertTrue(controller.state.value.isEnded)

            controller.attachExternalSubtitle(subUri, "subs_ended.srt")
            ShadowLooper.idleMainLooper()
            assertTrue(controller.state.value.isEnded)
            assertFalse(controller.exoPlayer!!.playWhenReady)
            assertFalse(controller.state.value.isBuffering)
            assertFalse(controller.isPrepareWatchdogActiveForTest())

            assertTrue(controller.retryCurrentPlayback())
            assertTrue(controller.hasExternalSubtitleConfigForTest())
            assertEquals("subs_ended.srt", controller.currentExternalSubtitleLabelForTest())
            assertTrue(controller.exoPlayer!!.playWhenReady)
        } finally {
            controller.release()
            ShadowLooper.idleMainLooper()
        }
    }

    // -------------------------------------------------------------------------
    // CORRECCIÓN 2: REGRANT SAF EXACTO, PROTECCIÓN CRUZADA Y ORIGEN SIN HEURÍSTICA
    // -------------------------------------------------------------------------

    @Test
    fun `MainViewModel regrantVideoSafFolderResult rejects wrong folder, deduplicates exact match, and protects music SAF`() = runBlocking {
        val expectedTree = "content://com.android.externalstorage.documents/tree/primary%3AMoviesExpected".toUri()
        val wrongTree = "content://com.android.externalstorage.documents/tree/primary%3AWrongFolder".toUri()
        val sharedMusicWrong = "content://com.android.externalstorage.documents/tree/primary%3AMusicShared".toUri()

        SafPermissionHelper.testPersistOverride = { uri ->
            app.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
        }
        val mainCtrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val mainAct = mainCtrl.get()
        try {
            val vm = ViewModelProvider(mainAct)[MainViewModel::class.java]
            val errors = mutableListOf<String>()
            val errJob = mainAct.lifecycleScope.launch {
                vm.safStatusMessage.collect { errors.add(it) }
            }

            // 1. Persisting a wrong folder that is NOT used elsewhere -> rejected, not saved, permission released
            app.contentResolver.takePersistableUriPermission(wrongTree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val wrongOutcome = vm.regrantVideoSafFolderResult(expectedTree.toString(), wrongTree)
            assertTrue(wrongOutcome is SafRegrantOutcome.WrongFolderSelected)
            awaitCondition { errors.isNotEmpty() }
            assertFalse(wrongTree.toString() in vm.prefs.value.videoSafFolderUris)
            assertFalse(
                "Wrong unused folder permission must be released",
                SafPermissionHelper.hasPersistedReadPermission(app, wrongTree)
            )

            // 2. If user selects a wrong folder that happens to be active in Music SAF -> reject for video, KEEP permission for Music!
            app.contentResolver.takePersistableUriPermission(sharedMusicWrong, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            vm.addSafFolder(sharedMusicWrong)
            awaitCondition { sharedMusicWrong.toString() in vm.prefs.value.safFolderUris }

            val sharedWrongOutcome = vm.regrantVideoSafFolderResult(expectedTree.toString(), sharedMusicWrong)
            assertTrue(sharedWrongOutcome is SafRegrantOutcome.WrongFolderSelected)
            assertFalse(sharedMusicWrong.toString() in vm.prefs.value.videoSafFolderUris)
            assertTrue(
                "Music SAF permission must NOT be released when rejecting it as video regrant",
                SafPermissionHelper.hasPersistedReadPermission(app, sharedMusicWrong)
            )

            // 3. Selecting the exact expected folder recovers cleanly without creating duplicates
            app.contentResolver.takePersistableUriPermission(expectedTree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            vm.addVideoSafFolder(expectedTree)
            awaitCondition { expectedTree.toString() in vm.prefs.value.videoSafFolderUris }

            val exactOutcome = vm.regrantVideoSafFolderResult(expectedTree.toString(), expectedTree)
            assertEquals(SafRegrantOutcome.Recovered(expectedTree.toString()), exactOutcome)
            assertEquals(1, vm.prefs.value.videoSafFolderUris.count { SafPermissionHelper.isSameSafTree(it, expectedTree.toString()) })
            errJob.cancel()
        } finally {
            mainCtrl.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `SafPermissionHelper classifies MediaStore, third-party DocumentsProvider, and UNKNOWN without dots-documents heuristic`() {
        val msUri = "content://media/external/video/media/44"
        assertEquals(
            SafSourceOrigin.MEDIA_STORE,
            SafPermissionHelper.classifyVideoSourceOrigin(app, msUri, emptySet())
        )

        val thirdPartyTree = "content://org.nextcloud.documents/tree/files%2FClips"
        val thirdPartyDocInTree = "content://org.nextcloud.documents/tree/files%2FClips/document/files%2FClips%2Fvid.mp4"
        assertEquals(
            SafSourceOrigin.SAF_TREE,
            SafPermissionHelper.classifyVideoSourceOrigin(app, thirdPartyDocInTree, setOf(thirdPartyTree))
        )
        assertEquals(
            thirdPartyTree,
            SafPermissionHelper.resolveExpectedTreeUriForVideo(thirdPartyDocInTree, null, setOf(thirdPartyTree))
        )

        // Authority containing ".documents" substring in a non-SAF custom provider is NOT treated as SAF blindly
        val bogusDocumentsUri = "content://com.fake.documents.viewer/item/99"
        assertEquals(
            SafSourceOrigin.UNKNOWN,
            SafPermissionHelper.classifyVideoSourceOrigin(app, bogusDocumentsUri, emptySet())
        )
    }

    @Test
    fun `VideoPlayerActivity regrant validates exact folder, supports third-party tree, and prompts on UNKNOWN`() = runBlocking {
        val thirdPartyTree = "content://com.google.android.apps.docs.storage/tree/acc1%3AVideos"
        val wrongTree = "content://com.android.externalstorage.documents/tree/primary%3AOther".toUri()
        val thirdPartyVideo = sampleVideo(
            idx = 20,
            uri = "$thirdPartyTree/document/acc1%3AVideos%2Fclip.mp4",
            title = "Drive Clip",
            folderPath = thirdPartyTree,
            isSaf = true
        )
        SafPermissionHelper.testPersistOverride = { true }

        val intentSaf = VideoPlayerActivity.createIntent(app, thirdPartyVideo)
        val ctrlSaf = Robolectric.buildActivity(VideoPlayerActivity::class.java, intentSaf).setup()
        val actSaf = ctrlSaf.get()
        try {
            // Wrong folder rejected
            val wrongRes = actSaf.handleSafRegrantSelection(wrongTree)
            assertTrue(wrongRes is SafRegrantOutcome.WrongFolderSelected)
            assertFalse(wrongTree.toString() in app.preferences.getSnapshot().videoSafFolderUris)

            // Exact matching third-party folder accepted
            val okRes = actSaf.handleSafRegrantSelection(thirdPartyTree.toUri())
            assertEquals(SafRegrantOutcome.Recovered(thirdPartyTree), okRes)
            assertTrue(thirdPartyTree in app.preferences.getSnapshot().videoSafFolderUris)
        } finally {
            ctrlSaf.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }

        // Unknown provider origin -> explicit prompt instead of blind provider guessing
        val unknownVideo = sampleVideo(
            idx = 21,
            uri = "content://custom.stream.provider/media/item99",
            title = "Unknown Stream",
            folderPath = "",
            isSaf = false
        )
        val ctrlUnknown = Robolectric.buildActivity(
            VideoPlayerActivity::class.java,
            VideoPlayerActivity.createIntent(app, unknownVideo)
        ).setup()
        val actUnknown = ctrlUnknown.get()
        try {
            actUnknown.triggerPermissionRecoveryForCurrentVideo()
            awaitCondition { actUnknown.lastUnknownOriginRecoveryShownForTest }
            assertTrue(actUnknown.lastUnknownOriginRecoveryShownForTest)
        } finally {
            ctrlUnknown.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }
    }

    // -------------------------------------------------------------------------
    // CORRECCIÓN 3: ANALYTICSLISTENER AISLA EVENTTIME POR VENTANA/GENERACIÓN
    // -------------------------------------------------------------------------

    @Test
    fun `AnalyticsListener isolates stale EventTime from Clip A even when active player already points to Clip B`() {
        val clipA = sampleVideo(31, uri = "content://media/external/video/media/301", title = "Clip A")
        val clipB = sampleVideo(32, uri = "content://media/external/video/media/302", title = "Clip B")
        val controller = newTestController()
        try {
            controller.startPlayback(listOf(clipA, clipB), 0, startFromBeginning = true, initialSpeed = 1.0f, subtitlesEnabled = false)
            val genA = controller.currentPlaybackGenerationForTest()

            assertTrue(controller.playNextInQueue())
            val genB = controller.currentPlaybackGenerationForTest()
            assertTrue(genB > genA)
            assertEquals(clipB.contentUri, controller.exoPlayer?.currentMediaItem?.mediaId)

            // Build an EventTime whose event timeline points to (clipA, genA) WHILE currentTimeline points to clipB
            val staleEventTimeA = controller.createEventTimeForVideoGenerationForTest(clipA, genA)
            assertEquals(clipB.contentUri, staleEventTimeA.currentTimeline.let { tl ->
                if (!tl.isEmpty) tl.getWindow(0, androidx.media3.common.Timeline.Window()).mediaItem.mediaId else null
            })

            controller.dispatchAnalyticsPlaybackStateForTest(staleEventTimeA, Player.STATE_READY)
            controller.dispatchAnalyticsIsPlayingForTest(staleEventTimeA, true)
            controller.dispatchAnalyticsRenderedFirstFrameForTest(staleEventTimeA)
            controller.dispatchAnalyticsTracksChangedForTest(staleEventTimeA, Tracks.EMPTY)
            controller.dispatchAnalyticsPlaybackStateForTest(staleEventTimeA, Player.STATE_ENDED)
            controller.dispatchAnalyticsPlayerErrorForTest(
                staleEventTimeA,
                PlaybackException("Stale IO error", null, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
            )
            ShadowLooper.idleMainLooper()

            assertEquals(clipB.contentUri, controller.state.value.video?.contentUri)
            assertFalse("Stale clipA first frame must not satisfy clipB", controller.state.value.isFirstFrameRendered)
            assertFalse("Stale clipA STATE_ENDED must not affect clipB", controller.state.value.isEnded)
            assertFalse("Stale clipA playing event must not affect clipB", controller.state.value.isPlaying)
            assertEquals(VideoErrorType.NONE, controller.state.value.errorType)
            assertTrue("ClipB watchdog must remain active", controller.isPrepareWatchdogActiveForTest())

            // Valid EventTime for (clipB, genB) succeeds normally
            val validEventTimeB = controller.createEventTimeForVideoGenerationForTest(clipB, genB)
            controller.dispatchAnalyticsPlaybackStateForTest(validEventTimeB, Player.STATE_READY)
            controller.dispatchAnalyticsRenderedFirstFrameForTest(validEventTimeB)
            ShadowLooper.idleMainLooper()

            assertTrue(controller.state.value.isFirstFrameRendered)
            assertEquals(VideoErrorType.NONE, controller.state.value.errorType)
            assertFalse(controller.isPrepareWatchdogActiveForTest())
            assertFalse(controller.isFirstFrameWatchdogActiveForTest())
        } finally {
            controller.release()
            ShadowLooper.idleMainLooper()
        }
    }

    // -------------------------------------------------------------------------
    // CORRECCIÓN 4: MANEJO EXPLÍCITO DE ERRORES EN PROGRESO DE COLA Y APPSCOPE
    // -------------------------------------------------------------------------

    @Test
    fun `updatePlaybackQueuePosition returns failure on IO error, preserves last valid session, and keeps appScope healthy`() = runBlocking {
        val dir = newTempDir("queue_err_repo")
        val store = VideoQueueSessionStore(dir)
        val repo = VideoRepositoryImpl(
            scanner = VideoMediaScanner(app),
            dao = AuroraDatabase.getInstance(app).auroraDao(),
            preferences = app.preferences,
            sessionStore = store,
            ioDispatcher = Dispatchers.IO
        )
        val uris = listOf("content://video/q/1", "content://video/q/2", "content://video/q/3")
        val sessionId = repo.registerPlaybackQueueDurable(uris, startIndex = 0).getOrThrow()

        val okRes = repo.updatePlaybackQueuePosition(sessionId, currentIndex = 1, activeVideoUri = uris[1], positionMs = 4_200L)
        assertTrue(okRes.isSuccess)

        store.writeFailureHook = { throw IOException("Simulated ENOSPC failure") }
        val failRes = repo.updatePlaybackQueuePosition(sessionId, currentIndex = 2, activeVideoUri = uris[2], positionMs = 9_800L)
        assertTrue("Write failure must return Result.failure", failRes.isFailure)
        assertTrue(failRes.exceptionOrNull() is IOException)
        store.writeFailureHook = null

        val inMemory = repo.resolvePlaybackQueueSession(sessionId)!!
        assertEquals(1, inMemory.currentIndex)
        assertEquals(4_200L, inMemory.positionMs)

        repo.evictInMemoryQueueCacheOnlyForTest()
        val onDisk = store.readSession(sessionId)!!
        assertEquals(1, onDisk.currentIndex)
        assertEquals(4_200L, onDisk.positionMs)

        // Verify sibling jobs in app.appScope still execute cleanly after unhandled exception inside SupervisorJob
        app.appScope.launch { throw IllegalStateException("Simulated stray coroutine error") }.join()
        val siblingDone = CompletableDeferred<Boolean>()
        app.appScope.launch { siblingDone.complete(true) }
        assertTrue(withTimeout(3_000L) { siblingDone.await() })
    }

    @Test
    fun `VideoPlayerActivity captures queue persistence error cleanly without crashing appScope`() = runBlocking {
        val v1 = sampleVideo(41, uri = "content://media/external/video/media/401", title = "V1")
        val v2 = sampleVideo(42, uri = "content://media/external/video/media/402", title = "V2")
        val sessionId = repoImpl.registerPlaybackQueueDurable(listOf(v1.contentUri, v2.contentUri), startIndex = 0).getOrThrow()

        val ctrl = Robolectric.buildActivity(
            VideoPlayerActivity::class.java,
            VideoPlayerActivity.createIntent(app, v1, queueSessionId = sessionId, startIndex = 0)
        ).setup()
        val act = ctrl.get()
        try {
            val vc = VideoPlayerActivity::class.java.getDeclaredField("videoController").apply {
                isAccessible = true
            }.get(act) as VideoPlayerController
            awaitCondition { vc.state.value.video?.contentUri == v1.contentUri }

            repoImpl.sessionStore.writeFailureHook = { throw IOException("Read-only filesystem") }
            assertTrue(vc.playNextInQueue())
            awaitCondition { act.lastQueuePersistErrorForTest != null }
            assertTrue(act.lastQueuePersistErrorForTest!!.contains("Read-only filesystem"))
        } finally {
            repoImpl.sessionStore.writeFailureHook = null
            ctrl.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }
    }

    // -------------------------------------------------------------------------
    // CORRECCIÓN 5: REEMPLAZO SEGURO API 24-25 Y BACKUP HUÉRFANO
    // -------------------------------------------------------------------------

    @Test
    fun `API 24-25 replacement failure creates backup, rolls back cleanly, and preserves v1 on disk`() = runBlocking {
        val dir = newTempDir("pre_oreo_rollback")
        val store = VideoQueueSessionStore(dir)
        val initial = VideoQueueSessionData(
            sessionId = "sess_rollback",
            queueUris = listOf("content://vid/1", "content://vid/2"),
            initialIndex = 0,
            currentIndex = 0,
            activeVideoUri = "content://vid/1",
            positionMs = 1_500L
        )
        store.writeSession(initial)

        store.forcePreOreoReplaceForTest = true
        store.renameStepOverrideForTest = { source, dest ->
            if (source.name.contains(".tmp.") && dest.name.endsWith(".json")) {
                false // Fail both direct overwrite and post-backup rename
            } else {
                source.renameTo(dest) // Allow backup -> target rollback
            }
        }

        val outcome = runCatching {
            store.updateSessionProgress("sess_rollback", 1, "content://vid/2", 25_000L)
        }
        assertTrue(outcome.isFailure)

        val preserved = store.readSession("sess_rollback")
        assertNotNull("Previous valid session MUST survive failed replacement", preserved)
        assertEquals(0, preserved!!.currentIndex)
        assertEquals(1_500L, preserved.positionMs)
        val remainingFiles = dir.listFiles().orEmpty().map { it.name }
        assertTrue("No orphan bak/tmp files should remain after clean rollback", remainingFiles == listOf("sess_rollback.json"))
    }

    @Test
    fun `API 24-25 backup fallback succeeds when direct overwrite is refused and orphan backup recovers on read`() = runBlocking {
        val dir = newTempDir("pre_oreo_success")
        val store = VideoQueueSessionStore(dir)
        val initial = VideoQueueSessionData(
            sessionId = "sess_recover",
            queueUris = listOf("content://vid/a", "content://vid/b"),
            initialIndex = 0,
            currentIndex = 0,
            activeVideoUri = "content://vid/a",
            positionMs = 2_000L
        )
        store.writeSession(initial)

        store.forcePreOreoReplaceForTest = true
        store.renameStepOverrideForTest = { source, dest ->
            // Simulate POSIX rename failing only when destination already exists, then succeeding once backed up & removed
            if (dest.exists()) false else source.renameTo(dest)
        }

        val updated = store.updateSessionProgress("sess_recover", 1, "content://vid/b", 8_400L)
        assertNotNull(updated)
        assertEquals(1, updated!!.currentIndex)
        assertEquals(8_400L, updated.positionMs)
        assertEquals(listOf("sess_recover.json"), dir.listFiles().orEmpty().map { it.name })

        // Now simulate interrupted cleanup where only .bak remains and target .json is missing
        val jsonFile = File(dir, "sess_recover.json")
        val bakFile = File(dir, "sess_recover.bak.99999")
        bakFile.writeBytes(jsonFile.readBytes())
        assertTrue(jsonFile.delete())

        val recovered = store.readSession("sess_recover")
        assertNotNull("Orphan verified backup must restore missing session json", recovered)
        assertEquals(8_400L, recovered!!.positionMs)
        assertTrue(jsonFile.exists())
        assertFalse(bakFile.exists())
    }
}
