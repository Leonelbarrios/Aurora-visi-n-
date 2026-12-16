package com.example

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.test.core.app.ApplicationProvider
import com.example.domain.model.ActiveMediaType
import com.example.domain.model.ActiveVideoSummary
import com.example.domain.model.AuroraRepeatMode
import com.example.domain.model.EqualizerState
import com.example.domain.model.GamingProfile
import com.example.domain.model.InterruptionPolicy
import com.example.domain.model.Track
import com.example.gaming.AuroraEngineMode
import com.example.performance.ArtworkCache
import com.example.performance.GamingModeController
import com.example.playback.AuroraEqualizerManager
import com.example.playback.AuroraPlaybackController
import com.example.presentation.MainViewModel
import com.example.service.AuroraPlaybackService
import com.example.ui.equalizer.EqualizerFragment
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
import org.robolectric.shadows.ShadowAudioManager
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AudioEnginePhase3Test {

    private lateinit var app: AuroraApplication

    private fun createTempWavUri(name: String): String {
        val file = File(app.cacheDir, "$name.wav")
        if (!file.exists()) {
            // Valid 0.5s stereo 44.1kHz 16-bit PCM WAV header + silence
            val sampleRate = 44100
            val channels = 2
            val bitsPerSample = 16
            val numSamples = sampleRate / 2
            val dataSize = numSamples * channels * (bitsPerSample / 8)
            val totalSize = 36 + dataSize
            val header = ByteArray(44)
            fun writeIntLE(offset: Int, value: Int) {
                header[offset] = (value and 0xFF).toByte()
                header[offset + 1] = ((value shr 8) and 0xFF).toByte()
                header[offset + 2] = ((value shr 16) and 0xFF).toByte()
                header[offset + 3] = ((value shr 24) and 0xFF).toByte()
            }
            fun writeShortLE(offset: Int, value: Int) {
                header[offset] = (value and 0xFF).toByte()
                header[offset + 1] = ((value shr 8) and 0xFF).toByte()
            }
            "RIFF".toByteArray().copyInto(header, 0)
            writeIntLE(4, totalSize)
            "WAVE".toByteArray().copyInto(header, 8)
            "fmt ".toByteArray().copyInto(header, 12)
            writeIntLE(16, 16)
            writeShortLE(20, 1) // PCM
            writeShortLE(22, channels)
            writeIntLE(24, sampleRate)
            writeIntLE(28, sampleRate * channels * (bitsPerSample / 8))
            writeShortLE(32, channels * (bitsPerSample / 8))
            writeShortLE(34, bitsPerSample)
            "data".toByteArray().copyInto(header, 36)
            writeIntLE(40, dataSize)
            FileOutputStream(file).use { fos ->
                fos.write(header)
                fos.write(ByteArray(dataSize))
            }
        }
        return Uri.fromFile(file).toString()
    }

    private fun sampleTracks(): List<Track> = listOf(
        Track(
            id = 1L,
            contentUri = createTempWavUri("track_1"),
            title = "Aurora Dawn",
            artist = "Nebula Ensemble",
            album = "Solar Drift",
            albumId = 10L,
            durationMs = 500L,
            folderPath = "/Music",
            folderName = "Music",
            genre = "Ambient",
            dateAddedSec = 100L,
            mimeType = "audio/wav",
            sizeBytes = 88_244L,
            artworkUri = "content://media/external/audio/albumart/10"
        ),
        Track(
            id = 2L,
            contentUri = createTempWavUri("track_2"),
            title = "Boreal Pulse",
            artist = "Cyan Horizon",
            album = "Ice Glass",
            albumId = 20L,
            durationMs = 500L,
            folderPath = "/Music",
            folderName = "Music",
            genre = "Electronic",
            dateAddedSec = 200L,
            mimeType = "audio/wav",
            sizeBytes = 88_244L
        ),
        Track(
            id = 3L,
            contentUri = createTempWavUri("track_3"),
            title = "Midnight Telemetry",
            artist = "Exynos Lab",
            album = "Low Overhead",
            albumId = 30L,
            durationMs = 500L,
            folderPath = "/Music",
            folderName = "Music",
            genre = "Synth",
            dateAddedSec = 300L,
            mimeType = "audio/wav",
            sizeBytes = 88_244L
        )
    )

    @Before
    fun resetAppState() = runBlocking {
        app = ApplicationProvider.getApplicationContext() as AuroraApplication
        app.preferences.setGamingProfile(GamingProfile.OFF)
        app.preferences.setPlayerVolume(1.0f)
        app.preferences.setAudioPlaybackSpeed(1.0f)
        app.preferences.setSkipSilenceEnabled(false)
        app.preferences.setInterruptionPolicy(InterruptionPolicy.DUCK_VOLUME)
        app.preferences.saveEqualizer(
            enabled = false,
            presetId = "flat",
            bandsMb = listOf(0, 0, 0, 0, 0),
            bassStrength = 0,
            virtualizerStrength = 0,
            balance = 0f
        )
    }

    private fun bindRealService(): Pair<org.robolectric.android.controller.ServiceController<AuroraPlaybackService>, AuroraPlaybackService> {
        val serviceController = Robolectric.buildService(AuroraPlaybackService::class.java).create()
        val service = serviceController.get()
        val binder = service.onBind(Intent(MediaSessionService.SERVICE_INTERFACE))
        assertNotNull("AuroraPlaybackService must expose MediaSessionService binder", binder)
        Shadows.shadowOf(app as Application).setComponentNameAndServiceForBindService(
            ComponentName(app, AuroraPlaybackService::class.java),
            binder
        )
        ShadowLooper.idleMainLooper()
        return serviceController to service
    }

    private fun extractSession(service: AuroraPlaybackService): MediaSession {
        val field = AuroraPlaybackService::class.java.getDeclaredField("mediaSession").apply {
            isAccessible = true
        }
        return field.get(service) as MediaSession
    }

    private fun buildExternalControllerInfo(packageName: String, pid: Int, uid: Int): MediaSession.ControllerInfo {
        val ctor = MediaSession.ControllerInfo::class.java.declaredConstructors
            .maxByOrNull { it.parameterCount }!!
            .apply { isAccessible = true }
        val remoteUserInfoClass = ctor.parameterTypes[0]
        val remoteUserInfo = remoteUserInfoClass
            .getConstructor(String::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .newInstance(packageName, pid, uid)
        val args = ctor.parameterTypes.mapIndexed { idx, type ->
            when {
                idx == 0 -> remoteUserInfo
                type == Int::class.javaPrimitiveType -> 0
                type == Boolean::class.javaPrimitiveType -> false
                type == Bundle::class.java -> Bundle.EMPTY
                else -> null
            }
        }.toTypedArray()
        return ctor.newInstance(*args) as MediaSession.ControllerInfo
    }

    private fun awaitCondition(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            if (predicate()) return
            Thread.sleep(15L)
        }
        ShadowLooper.idleMainLooper()
        assertTrue("Timed out waiting for playback condition", predicate())
    }

    @Test
    fun `controller defers cold playTracks and session restore over real service binder, manages queue, and reconnects after disconnectIfIdle`() {
        val (serviceController, service) = bindRealService()
        val tracks = sampleTracks()
        val controller = AuroraPlaybackController(app, app.preferences, GamingModeController(ArtworkCache(app)))
        try {
            controller.updateTrackCatalog(tracks)

            // 1. Cold session restore called BEFORE connect completes must queue & populate track once connected (paused)
            controller.restoreLastSessionIfAvailable(tracks, tracks[1].contentUri, 250L)
            awaitCondition { controller.state.value.isServiceConnected && controller.state.value.currentTrack != null }
            assertEquals(tracks[1].contentUri, controller.state.value.currentTrack?.contentUri)
            assertEquals(1, controller.state.value.currentIndex)
            assertFalse(controller.state.value.isPlaying)

            // 2. Disconnect while idle (simulates onBackground while paused), then call playTracks while disconnected -> reconnects & sets queue
            controller.disconnectIfIdle()
            ShadowLooper.idleMainLooper()
            assertFalse(controller.state.value.isServiceConnected)

            controller.playTracks(tracks.take(2), startIndex = 0, startPositionMs = 100L)
            awaitCondition {
                controller.state.value.isServiceConnected &&
                    controller.state.value.queue.size == 2 &&
                    controller.state.value.currentTrack?.contentUri == tracks[0].contentUri
            }
            val session = extractSession(service)
            assertTrue(session.player.playWhenReady)

            // 3. Queue manipulation (addToQueueNext, moveQueueItem, removeFromQueue, shuffle/repeat modes, volume, speed)
            controller.addToQueueNext(tracks[2])
            ShadowLooper.idleMainLooper()
            assertEquals(3, controller.state.value.queue.size)
            assertEquals(tracks[2].contentUri, controller.state.value.queue[1].contentUri)

            controller.moveQueueItem(1, 2)
            ShadowLooper.idleMainLooper()
            assertEquals(tracks[2].contentUri, controller.state.value.queue[2].contentUri)

            controller.clearUpcomingQueue()
            ShadowLooper.idleMainLooper()
            assertEquals(1, controller.state.value.queue.size)

            controller.toggleShuffle()
            controller.cycleRepeatMode()
            controller.setVolume(0.65f)
            controller.setPlaybackSpeed(1.25f)
            awaitCondition {
                controller.state.value.shuffleEnabled &&
                    controller.state.value.repeatMode == AuroraRepeatMode.ALL &&
                    kotlin.math.abs(controller.state.value.volume - 0.65f) < 0.01f &&
                    kotlin.math.abs(controller.state.value.playbackSpeed - 1.25f) < 0.01f
            }

            // Verify preference persistence of modes, volume, speed, and full track metadata
            runBlocking {
                val deadline = System.currentTimeMillis() + 2_000L
                var snap = app.preferences.getSnapshot()
                while ((
                        !snap.shuffleEnabled ||
                            snap.repeatMode != AuroraRepeatMode.ALL ||
                            kotlin.math.abs(snap.playerVolume - 0.65f) >= 0.01f ||
                            kotlin.math.abs(snap.audioPlaybackSpeed - 1.25f) >= 0.01f ||
                            snap.lastTrackTitle != tracks[0].title
                        ) && System.currentTimeMillis() < deadline
                ) {
                    ShadowLooper.idleMainLooper()
                    Thread.sleep(15L)
                    snap = app.preferences.getSnapshot()
                }
                assertTrue(snap.shuffleEnabled)
                assertEquals(AuroraRepeatMode.ALL, snap.repeatMode)
                assertEquals(0.65f, snap.playerVolume, 0.01f)
                assertEquals(1.25f, snap.audioPlaybackSpeed, 0.01f)
                assertEquals(tracks[0].contentUri, snap.lastTrackUri)
                assertEquals(tracks[0].title, snap.lastTrackTitle)
                assertEquals(tracks[0].artist, snap.lastTrackArtist)
            }

            // 4. Pause & disconnectIfIdle -> then trigger addTracksToQueueEnd -> controller must auto-reconnect cleanly
            controller.pause()
            awaitCondition { !controller.state.value.isPlaying }
            controller.disconnectIfIdle()
            ShadowLooper.idleMainLooper()
            assertFalse(controller.state.value.isServiceConnected)

            controller.addTracksToQueueEnd(listOf(tracks[2]))
            awaitCondition {
                controller.state.value.isServiceConnected &&
                    controller.state.value.queue.any { it.contentUri == tracks[2].contentUri }
            }
        } finally {
            controller.pause()
            controller.disconnectIfIdle()
            serviceController.destroy()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `session callback restricts internal commands for untrusted callers and restores metadata on playback resumption`() {
        val tracks = sampleTracks()
        runBlocking {
            app.preferences.saveLastPlayback(
                uri = tracks[0].contentUri,
                positionMs = 300L,
                title = tracks[0].title,
                artist = tracks[0].artist,
                album = tracks[0].album,
                artworkUri = tracks[0].artworkUri
            )
        }

        val (serviceController, service) = bindRealService()
        val controller = AuroraPlaybackController(app, app.preferences, GamingModeController(ArtworkCache(app)))
        try {
            val session = extractSession(service)
            controller.connect()
            awaitCondition { controller.state.value.isServiceConnected && session.connectedControllers.isNotEmpty() }

            val trusted = session.connectedControllers.first()
            val untrusted = buildExternalControllerInfo("com.external.untrusted", 9999, 99999)

            val innerCbClass = Class.forName("com.example.service.AuroraPlaybackService\$AuroraSessionCallback")
            val ctor = innerCbClass.getDeclaredConstructor(AuroraPlaybackService::class.java).apply { isAccessible = true }
            val callback = ctor.newInstance(service) as MediaSession.Callback

            val untrustedConn = callback.onConnect(session, untrusted)
            assertFalse(untrustedConn.availableSessionCommands.contains(SessionCommand(AuroraPlaybackService.CMD_SET_BALANCE, Bundle.EMPTY)))
            assertFalse(untrustedConn.availableSessionCommands.contains(SessionCommand(AuroraPlaybackService.CMD_STOP_PLAYBACK, Bundle.EMPTY)))
            assertTrue(untrustedConn.availablePlayerCommands.contains(Player.COMMAND_PLAY_PAUSE))
            assertTrue(untrustedConn.availablePlayerCommands.contains(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))

            val trustedConn = callback.onConnect(session, trusted)
            assertTrue(trustedConn.availableSessionCommands.contains(SessionCommand(AuroraPlaybackService.CMD_SET_BALANCE, Bundle.EMPTY)))
            assertTrue(trustedConn.availableSessionCommands.contains(SessionCommand(AuroraPlaybackService.CMD_TOGGLE_GAMING, Bundle.EMPTY)))
            assertTrue(trustedConn.availableSessionCommands.contains(SessionCommand(AuroraPlaybackService.CMD_STOP_PLAYBACK, Bundle.EMPTY)))

            val deniedResult = callback.onCustomCommand(
                session,
                untrusted,
                SessionCommand(AuroraPlaybackService.CMD_SET_BALANCE, Bundle.EMPTY),
                Bundle()
            ).get()
            assertEquals(SessionError.ERROR_PERMISSION_DENIED, deniedResult.resultCode)

            val resumption = callback.onPlaybackResumption(session, trusted).get()
            assertEquals(1, resumption.mediaItems.size)
            assertEquals(tracks[0].contentUri, resumption.mediaItems[0].mediaId)
            assertEquals(tracks[0].title, resumption.mediaItems[0].mediaMetadata.title.toString())
            assertEquals(tracks[0].artist, resumption.mediaItems[0].mediaMetadata.artist.toString())
            assertEquals(300L, resumption.startPositionMs)
        } finally {
            controller.disconnectIfIdle()
            serviceController.destroy()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `audio focus interruptions honor policy and delayed gain resumes playback while updating coordinator`() {
        val (serviceController, service) = bindRealService()
        val tracks = sampleTracks()
        val controller = AuroraPlaybackController(app, app.preferences, GamingModeController(ArtworkCache(app)))
        try {
            controller.playTracks(tracks, 0, 0L)
            awaitCondition { controller.state.value.isServiceConnected }

            val session = extractSession(service)
            val afField = AuroraPlaybackService::class.java.getDeclaredField("afChangeListener").apply { isAccessible = true }
            val afListener = afField.get(service) as AudioManager.OnAudioFocusChangeListener

            val audioManager = app.getSystemService(AudioManager::class.java)
            val shadowAm: ShadowAudioManager = Shadows.shadowOf(audioManager)
            assertNotNull(shadowAm)

            // Ensure player is active (playing or buffering with playWhenReady) and test DUCK_VOLUME
            session.player.volume = 0.8f
            session.player.play()
            ShadowLooper.idleMainLooper()
            awaitCondition { session.player.isPlaying || (session.player.playWhenReady && session.player.playbackState == Player.STATE_BUFFERING) }

            afListener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
            ShadowLooper.idleMainLooper()
            assertEquals(0.20f, session.player.volume, 0.02f)

            afListener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
            ShadowLooper.idleMainLooper()
            assertEquals(0.8f, session.player.volume, 0.02f)

            // Delayed focus scenario: if AUDIOFOCUS_REQUEST_DELAYED occurred, flag causes play on AUDIOFOCUS_GAIN
            val delayedField = AuroraPlaybackService::class.java.getDeclaredField("playPendingDelayedFocusGain").apply {
                isAccessible = true
            }
            app.mediaCoordinator.onVideoPlaybackStarting(
                ActiveVideoSummary("content://video/1", "Clip", 10_000L, 0L, true)
            )
            assertEquals(ActiveMediaType.VIDEO, app.mediaCoordinator.activeMediaType.value)
            delayedField.setBoolean(service, true)
            afListener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
            ShadowLooper.idleMainLooper()
            assertFalse(delayedField.getBoolean(service))
            assertEquals(ActiveMediaType.MUSIC, app.mediaCoordinator.activeMediaType.value)
            assertNull(app.mediaCoordinator.activeVideoSummary.value)

            // Exiting video without resuming music leaves active type NONE when music paused
            app.mediaCoordinator.onVideoPlaybackStarting(
                ActiveVideoSummary("content://video/2", "Clip 2", 10_000L, 0L, true)
            )
            controller.pause()
            awaitCondition { !controller.state.value.isPlaying }
            app.mediaCoordinator.onVideoPlaybackReleased()
            assertEquals(ActiveMediaType.NONE, app.mediaCoordinator.activeMediaType.value)
        } finally {
            controller.pause()
            controller.disconnectIfIdle()
            serviceController.destroy()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `equalizer releases dsp handles cleanly when disabled and locks switch in gaming extreme`() {
        val eqManager = AuroraEqualizerManager()
        eqManager.attachToAudioSession(
            audioSessionId = 42,
            currentState = EqualizerState(enabled = false, bandLevelsMb = listOf(100, -200, 300, 0, 150))
        )
        assertFalse(eqManager.state.value.enabled)
        eqManager.release()

        Shadows.shadowOf(app as Application).setComponentNameAndServiceForBindService(
            ComponentName(app, AuroraPlaybackService::class.java),
            android.os.Binder()
        )
        val activityController = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = activityController.get()
        try {
            ShadowLooper.idleMainLooper()

            activity.openEqualizerScreen()
            ShadowLooper.idleMainLooper()
            val eqFrag = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as EqualizerFragment
            val eqSwitch = eqFrag.requireView().findViewById<MaterialSwitch>(R.id.switch_eq_enabled)
            assertTrue(eqSwitch.isEnabled)

            val vm = ViewModelProvider(activity)[MainViewModel::class.java]
            vm.setGamingProfile(GamingProfile.EXTREME)
            ShadowLooper.idleMainLooper()

            assertEquals(AuroraEngineMode.GAMING_EXTREME, vm.engineSpec.value.mode)
            assertFalse("switch_eq_enabled must be disabled in Gaming Extreme", eqSwitch.isEnabled)

            vm.setGamingProfile(GamingProfile.OFF)
            ShadowLooper.idleMainLooper()
            assertTrue("switch_eq_enabled must re-enable after exiting Gaming Extreme", eqSwitch.isEnabled)
        } finally {
            activityController.pause().stop().destroy()
        }
    }

    @Test
    fun `concurrent shuffle and repeat persistence updates atomically without overwriting each other`() {
        runBlocking {
            app.preferences.setShuffleEnabled(false)
            app.preferences.setRepeatMode(AuroraRepeatMode.OFF)

            // Stress concurrent single-key mutations on Dispatchers.IO across 20 cycles
            repeat(20) { cycle ->
                val expectedShuffle = cycle % 2 == 0
                val expectedRepeat = when (cycle % 3) {
                    0 -> AuroraRepeatMode.ONE
                    1 -> AuroraRepeatMode.ALL
                    else -> AuroraRepeatMode.OFF
                }
                coroutineScope {
                    launch(Dispatchers.IO) { app.preferences.setShuffleEnabled(expectedShuffle) }
                    launch(Dispatchers.IO) { app.preferences.setRepeatMode(expectedRepeat) }
                }
                val snap = app.preferences.getSnapshot()
                assertEquals("Shuffle lost in concurrent write cycle $cycle", expectedShuffle, snap.shuffleEnabled)
                assertEquals("Repeat lost in concurrent write cycle $cycle", expectedRepeat, snap.repeatMode)
            }
        }

        // Also verify simultaneous toggleShuffle + cycleRepeatMode through connected AuroraPlaybackController
        runBlocking {
            app.preferences.setShuffleEnabled(false)
            app.preferences.setRepeatMode(AuroraRepeatMode.OFF)
        }
        val (serviceController, _) = bindRealService()
        val controller = AuroraPlaybackController(app, app.preferences, GamingModeController(ArtworkCache(app)))
        try {
            controller.playTracks(sampleTracks(), 0, 0L)
            awaitCondition { controller.state.value.isServiceConnected }

            controller.toggleShuffle()
            controller.cycleRepeatMode()
            awaitCondition {
                controller.state.value.shuffleEnabled &&
                    controller.state.value.repeatMode == AuroraRepeatMode.ALL
            }

            runBlocking {
                val deadline = System.currentTimeMillis() + 2_000L
                var snap = app.preferences.getSnapshot()
                while ((!snap.shuffleEnabled || snap.repeatMode != AuroraRepeatMode.ALL) &&
                    System.currentTimeMillis() < deadline
                ) {
                    ShadowLooper.idleMainLooper()
                    Thread.sleep(15L)
                    snap = app.preferences.getSnapshot()
                }
                assertTrue("Shuffle preference must remain true", snap.shuffleEnabled)
                assertEquals(AuroraRepeatMode.ALL, snap.repeatMode)
            }
        } finally {
            controller.pause()
            controller.disconnectIfIdle()
            serviceController.destroy()
            ShadowLooper.idleMainLooper()
        }
    }
}
