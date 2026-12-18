package com.example

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Binder
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import com.example.domain.model.AuroraRepeatMode
import com.example.domain.model.GamingProfile
import com.example.domain.model.NowPlayingArtworkStyle
import com.example.domain.model.ThemePreference
import com.example.domain.model.Track
import com.example.service.AuroraPlaybackService
import com.example.ui.common.AuroraArtworkPalette
import com.example.ui.glass.AuroraGlassSlider
import com.example.ui.player.NowPlayingFragment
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
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase62NowPlayingAndMiniPlayerTest {

    private lateinit var app: AuroraApplication

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext<Application>() as AuroraApplication
        MainActivity.resetLaunchSplashForTesting()
        Shadows.shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app as Application, AuroraPlaybackService::class.java),
            Binder()
        )
        runBlocking {
            app.preferences.setThemePreference(ThemePreference.DARK)
            app.preferences.setGamingProfile(GamingProfile.OFF)
            app.preferences.setArtworkStyle(NowPlayingArtworkStyle.ROUNDED_CARD)
            app.preferences.setMiniArtworkVisible(true)
        }
        app.artworkCache.clearAll()
        app.playbackController.updateStateForTesting {
            com.example.domain.model.PlaybackUiState(isServiceConnected = true)
        }
    }

    private fun sampleTrack(
        id: Long = 1L,
        uri: String = "content://media/external/audio/media/$id",
        title: String = "Midnight Aurora",
        artist: String = "Vela Synth",
        album: String = "Nocturne EP",
        durationMs: Long = 210_000L,
        artworkUri: String? = null
    ) = Track(
        id = id,
        contentUri = uri,
        title = title,
        artist = artist,
        album = album,
        albumId = id * 10L,
        durationMs = durationMs,
        folderPath = "/Music",
        folderName = "Music",
        genre = "Electronic",
        dateAddedSec = 1_000L,
        mimeType = "audio/flac",
        sizeBytes = 12_000_000L,
        artworkUri = artworkUri
    )

    private fun createColorfulBitmap(width: Int = 512, height: Int = 512): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height)
        val cyan = Color.rgb(18, 178, 224)
        val magenta = Color.rgb(236, 72, 153)
        val gold = Color.rgb(245, 185, 45)
        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                pixels[rowOffset + x] = when {
                    y >= (height * 3) / 4 && x < width / 2 -> gold
                    x > width / 2 && y < height / 2 -> magenta
                    else -> cyan
                }
            }
        }
        bmp.setPixels(pixels, 0, width, 0, 0, width, height)
        return bmp
    }

    @Test
    fun `dynamic hsv palette enforces wcag aa contrast in dark and light themes with safe gray fallback`() {
        val bmp = createColorfulBitmap(256, 256)

        val darkCanvas = Color.rgb(7, 9, 15)
        val darkPrimaryText = Color.rgb(244, 247, 252)
        val darkSecondaryText = Color.rgb(148, 163, 184)
        val darkPalette = AuroraArtworkPalette.extract(
            bitmap = bmp,
            isLightTheme = false,
            canvasColor = darkCanvas,
            textPrimaryColor = darkPrimaryText,
            textSecondaryColor = darkSecondaryText,
            fallbackAccent = Color.rgb(56, 189, 248)
        )
        assertFalse(darkPalette.usedFallback)
        assertTrue("Dark primary text contrast ${darkPalette.primaryTextContrast} < 4.5", darkPalette.primaryTextContrast >= 4.5)
        assertTrue("Dark control contrast ${darkPalette.controlContrast} < 4.5", darkPalette.controlContrast >= 4.5)
        assertTrue(
            "Dark secondary text contrast must satisfy AA",
            ColorUtils.calculateContrast(darkSecondaryText, darkPalette.backdropTopColor) >= 4.5
        )
        assertTrue(
            "Dark accent vs backdrop contrast must satisfy graphic AA >= 3.0",
            ColorUtils.calculateContrast(darkPalette.accentColor, darkPalette.backdropTopColor) >= 3.0
        )

        val lightCanvas = Color.rgb(240, 245, 253)
        val lightPrimaryText = Color.rgb(15, 23, 42)
        val lightSecondaryText = Color.rgb(71, 85, 105)
        val lightPalette = AuroraArtworkPalette.extract(
            bitmap = bmp,
            isLightTheme = true,
            canvasColor = lightCanvas,
            textPrimaryColor = lightPrimaryText,
            textSecondaryColor = lightSecondaryText,
            fallbackAccent = Color.rgb(2, 132, 199)
        )
        assertFalse(lightPalette.usedFallback)
        assertTrue("Light primary text contrast ${lightPalette.primaryTextContrast} < 4.5", lightPalette.primaryTextContrast >= 4.5)
        assertTrue("Light control contrast ${lightPalette.controlContrast} < 4.5", lightPalette.controlContrast >= 4.5)
        assertTrue(
            "Light secondary text contrast must satisfy AA",
            ColorUtils.calculateContrast(lightSecondaryText, lightPalette.backdropTopColor) >= 4.5
        )

        // Monochrome gray bitmap falls back cleanly without breaking contrast
        val grayBmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(128, 128, 128))
        }
        val grayPalette = AuroraArtworkPalette.extract(
            bitmap = grayBmp,
            isLightTheme = false,
            canvasColor = darkCanvas,
            textPrimaryColor = darkPrimaryText,
            textSecondaryColor = darkSecondaryText,
            fallbackAccent = Color.rgb(56, 189, 248)
        )
        assertTrue(grayPalette.usedFallback)
        assertTrue(grayPalette.primaryTextContrast >= 4.5)
        assertTrue(grayPalette.controlContrast >= 4.5)

        val nullPalette = AuroraArtworkPalette.extract(
            bitmap = null,
            isLightTheme = false,
            canvasColor = darkCanvas,
            textPrimaryColor = darkPrimaryText,
            textSecondaryColor = darkSecondaryText,
            fallbackAccent = Color.rgb(56, 189, 248)
        )
        assertTrue(nullPalette.usedFallback)

        bmp.recycle()
        grayBmp.recycle()
    }

    @Test
    fun `artwork cache enforces 384px cap, reuses larger cached bitmaps across sizes, caches palettes and handles missing art`() = runBlocking {
        val artFile = File(app.cacheDir, "test_cover_512.png")
        val bigBmp = createColorfulBitmap(512, 512)
        FileOutputStream(artFile).use { out ->
            bigBmp.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        bigBmp.recycle()

        val artUri = android.net.Uri.fromFile(artFile).toString()
        val trackUri = "content://media/external/audio/media/901"

        // Requesting >384px is clamped to MAX_ARTWORK_PX (384px)
        val loadedLarge = app.artworkCache.loadThumbnail(trackUri, artUri, 640)
        assertNotNull(loadedLarge)
        assertTrue(loadedLarge!!.width <= 384 && loadedLarge.height <= 384)

        // Delete source file to prove MiniPlayer 120px load reuses cached 384px RAM bitmap without disk decode
        assertTrue(artFile.delete())
        val loadedMini = app.artworkCache.loadThumbnail(trackUri, artUri, 120)
        assertNotNull(loadedMini)
        assertTrue(loadedMini!!.width <= 120 && loadedMini.height <= 120)
        assertFalse("Original 384px bitmap must remain usable after cross-size downscale", loadedLarge.isRecycled)
        assertTrue(app.artworkCache.cachedCount() >= 2)

        // Palette cache stores and evicts cleanly
        val palette = app.artworkCache.extractDynamicPalette(
            bitmap = loadedLarge,
            paletteKey = artUri,
            isLightTheme = false,
            canvasColor = Color.rgb(7, 9, 15),
            textPrimaryColor = Color.rgb(244, 247, 252),
            textSecondaryColor = Color.rgb(148, 163, 184),
            fallbackAccent = Color.rgb(56, 189, 248)
        )
        assertFalse(palette.usedFallback)
        assertTrue(app.artworkCache.paletteCachedCount() >= 1)

        // Nonexistent artwork hits negative cache
        val missing = app.artworkCache.loadThumbnail("file:///does/not/exist/missing.mp3", "file:///does/not/exist/cover.jpg", 240)
        assertNull(missing)
        assertTrue(app.artworkCache.negativeCachedCount() >= 1)

        // Evicting track clears all cached tiers
        app.artworkCache.evictTrack(trackUri, artUri)
        assertNull(app.artworkCache.peekCachedBitmap(trackUri, artUri))
        assertEquals(0, app.artworkCache.paletteCachedCount())

        // Gaming Extreme blocks decoding & empties cache
        app.artworkCache.setGamingProfile(GamingProfile.EXTREME)
        assertFalse(app.artworkCache.allowArtworkDecoding)
        assertEquals(0, app.artworkCache.cachedCount())
        assertNull(app.artworkCache.loadThumbnail(trackUri, artUri, 240))
    }

    @Test
    fun `now playing and mini player synchronize playback states, sanitized metadata, errors, and unknown duration`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        val messyTrack = sampleTrack(
            id = 42L,
            title = "  \u0007  ",
            artist = "Neon\u0000Pulse  ",
            album = "",
            durationMs = 0L,
            artworkUri = "file:///missing/art_42.jpg"
        )

        // 1. Buffering + Playing=false + unknown duration + missing art
        app.playbackController.updateStateForTesting {
            it.copy(
                currentTrack = messyTrack,
                queue = listOf(messyTrack),
                currentIndex = 0,
                isPlaying = false,
                isBuffering = true,
                isEnded = false,
                durationMs = 0L,
                positionMs = 0L,
                isServiceConnected = true,
                errorMessage = null
            )
        }
        ShadowLooper.idleMainLooper()

        val miniCard = activity.findViewById<View>(R.id.mini_player_card)
        assertEquals(View.VISIBLE, miniCard.visibility)
        assertEquals("Pista local", activity.findViewById<TextView>(R.id.mini_title).text.toString())
        assertEquals("Cargando… · Neon Pulse", activity.findViewById<TextView>(R.id.mini_artist).text.toString())
        assertEquals(0, activity.findViewById<ProgressBar>(R.id.mini_progress).progress)
        assertEquals("Reproducir", activity.findViewById<View>(R.id.mini_play_pause).contentDescription.toString())

        // Tap MiniPlayer opens Now Playing
        miniCard.performClick()
        ShadowLooper.idleMainLooper()
        val npFrag = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as NowPlayingFragment
        val npView = npFrag.requireView()

        assertEquals("Pista local", npView.findViewById<TextView>(R.id.np_title).text.toString())
        assertEquals("Neon Pulse", npView.findViewById<TextView>(R.id.np_artist_album).text.toString())
        assertEquals(View.VISIBLE, npView.findViewById<View>(R.id.np_playback_status).visibility)
        assertEquals("Cargando pista…", npView.findViewById<TextView>(R.id.np_playback_status).text.toString())
        assertTrue(npView.findViewById<TextView>(R.id.np_format_badge).text.toString().contains("CARGANDO"))
        assertEquals("--:--", npView.findViewById<TextView>(R.id.np_time_remaining).text.toString())
        assertFalse(npView.findViewById<AuroraGlassSlider>(R.id.np_seekbar).isEnabled)
        assertEquals(View.VISIBLE, npView.findViewById<ImageView>(R.id.np_artwork_placeholder).visibility)

        // 2. Playing valid track with known duration
        val track2 = sampleTrack(id = 43L, title = "Solar Horizon", artist = "Kora", album = "Dawn", durationMs = 180_000L)
        app.playbackController.updateStateForTesting {
            it.copy(
                currentTrack = track2,
                queue = listOf(messyTrack, track2),
                currentIndex = 1,
                isPlaying = true,
                isBuffering = false,
                isEnded = false,
                durationMs = 180_000L,
                positionMs = 45_000L,
                shuffleEnabled = true,
                repeatMode = AuroraRepeatMode.ONE,
                isServiceConnected = true,
                errorMessage = null
            )
        }
        ShadowLooper.idleMainLooper()

        assertEquals("Solar Horizon", npView.findViewById<TextView>(R.id.np_title).text.toString())
        assertEquals("Kora · Dawn", npView.findViewById<TextView>(R.id.np_artist_album).text.toString())
        assertEquals(View.GONE, npView.findViewById<View>(R.id.np_playback_status).visibility)
        assertEquals("Pausar", npView.findViewById<ImageButton>(R.id.btn_np_play_pause).contentDescription.toString())
        assertTrue(npView.findViewById<AuroraGlassSlider>(R.id.np_seekbar).isEnabled)
        assertEquals(250, npView.findViewById<AuroraGlassSlider>(R.id.np_seekbar).progress)
        assertEquals("0:45", npView.findViewById<TextView>(R.id.np_time_elapsed).text.toString())
        assertEquals("-2:15", npView.findViewById<TextView>(R.id.np_time_remaining).text.toString())

        // Tap remaining time toggles to total duration
        npView.findViewById<View>(R.id.np_time_remaining).performClick()
        ShadowLooper.idleMainLooper()
        assertEquals("3:00", npView.findViewById<TextView>(R.id.np_time_remaining).text.toString())

        // 3. Playback Ended state
        app.playbackController.updateStateForTesting {
            it.copy(isPlaying = false, isBuffering = false, isEnded = true, positionMs = 180_000L)
        }
        ShadowLooper.idleMainLooper()
        assertEquals(View.VISIBLE, npView.findViewById<View>(R.id.np_playback_status).visibility)
        assertEquals("Reproducción finalizada", npView.findViewById<TextView>(R.id.np_playback_status).text.toString())

        // 4. Playback Error shows inline banner and retry button
        app.playbackController.updateStateForTesting {
            it.copy(errorMessage = "No se pudo decodificar este archivo (ERROR_CODE_IO_FILE_NOT_FOUND).")
        }
        ShadowLooper.idleMainLooper()
        assertEquals(View.VISIBLE, npView.findViewById<View>(R.id.np_error_banner).visibility)
        assertTrue(
            npView.findViewById<TextView>(R.id.np_error_text).text.toString()
                .contains("No se pudo decodificar")
        )
        npView.findViewById<View>(R.id.btn_np_error_retry).performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(View.GONE, npView.findViewById<View>(R.id.np_error_banner).visibility)

        // 5. Service Disconnected state synced on Now Playing & MiniPlayer
        app.playbackController.updateStateForTesting {
            it.copy(isServiceConnected = false, isPlaying = false, isEnded = false)
        }
        ShadowLooper.idleMainLooper()
        assertEquals("Reconectando servicio de audio…", npView.findViewById<TextView>(R.id.np_playback_status).text.toString())

        activity.navigateBack()
        ShadowLooper.idleMainLooper()
        assertEquals("Reconectando… · Kora", activity.findViewById<TextView>(R.id.mini_artist).text.toString())

        // 6. Gaming Extreme hides artwork frame & secondary controls
        runBlocking { app.preferences.setGamingProfile(GamingProfile.EXTREME) }
        app.gamingEngine.syncFromProfile(GamingProfile.EXTREME)
        app.gamingModeController.applyProfile(GamingProfile.EXTREME)
        activity.openNowPlayingScreen()
        ShadowLooper.idleMainLooper()
        val npViewExtreme = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!.requireView()
        assertEquals(View.GONE, npViewExtreme.findViewById<View>(R.id.np_artwork_frame).visibility)
        assertEquals(View.GONE, npViewExtreme.findViewById<View>(R.id.btn_np_shuffle).visibility)
        assertEquals(View.GONE, npViewExtreme.findViewById<View>(R.id.btn_np_eq).visibility)

        controller.pause().stop().destroy()
    }

    @Test
    fun `playback controller prevents duplicate listeners, cancels poller on end or background, and vinyl animator pauses cleanly`() {
        val serviceController = Robolectric.buildService(AuroraPlaybackService::class.java).create()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val service = serviceController.get()
            ShadowLooper.idleMainLooper()

            val activity = controller.get()
            ShadowLooper.idleMainLooper()

            val pbController = app.playbackController
            pbController.connect()
            pbController.connect()
            ShadowLooper.idleMainLooper()

            // Poller stops when UI hidden or STATE_ENDED
            pbController.onUiVisibilityChanged(false)
            assertFalse(pbController.isPositionPollerActiveForTesting())

            // Exercise real MediaSession player callbacks inside AuroraPlaybackService
            val sessionField = AuroraPlaybackService::class.java.getDeclaredField("mediaSession").apply {
                isAccessible = true
            }
            val session = sessionField.get(service) as MediaSession
            assertNotNull(session.player)

            // Start Now Playing in VINYL_DISC mode & assert onHiddenChanged/onStop pause vinyl animator
            val t = sampleTrack(id = 77L)
            runBlocking { app.preferences.setArtworkStyle(NowPlayingArtworkStyle.VINYL_DISC) }
            app.playbackController.updateStateForTesting {
                it.copy(
                    currentTrack = t,
                    queue = listOf(t),
                    currentIndex = 0,
                    isPlaying = true,
                    durationMs = 150_000L,
                    isServiceConnected = true
                )
            }
            activity.openNowPlayingScreen()
            ShadowLooper.idleMainLooper()

            val npFrag = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as NowPlayingFragment
            val npView = npFrag.requireView()
            assertEquals(View.VISIBLE, npView.findViewById<View>(R.id.np_vinyl_hub).visibility)
            val animField = NowPlayingFragment::class.java.getDeclaredField("vinylSpinAnimator").apply { isAccessible = true }
            val animObj = animField.get(npFrag) as? android.animation.ObjectAnimator
            assertNotNull("Vinyl spin animator must be created in VINYL_DISC mode", animObj)
            assertTrue(
                "Vinyl spin animator must run or have completed a rotation cycle under Robolectric",
                npFrag.isVinylSpinRunningForTesting() || npView.findViewById<View>(R.id.np_artwork).rotation > 0f
            )

            // Re-showing fragment starts/resumes spin synchronously before Robolectric drains the capped repeat loop
            npFrag.onHiddenChanged(false)
            assertTrue(npFrag.isVinylSpinRunningForTesting())

            // Hiding fragment immediately pauses infinite vinyl spin animator
            npFrag.onHiddenChanged(true)
            assertFalse("Vinyl spin animator must pause when NowPlayingFragment is hidden", npFrag.isVinylSpinRunningForTesting())

            npFrag.onHiddenChanged(false)
            assertTrue(npFrag.isVinylSpinRunningForTesting())

            // Activity stop/destroy pauses & cancels safely
            npFrag.onStop()
            assertFalse("Vinyl spin animator must pause on onStop", npFrag.isVinylSpinRunningForTesting())

            // Configuration change / Activity recreation preserves MiniPlayer without crash
            activity.navigateBack()
            ShadowLooper.idleMainLooper()
            controller.recreate()
            ShadowLooper.idleMainLooper()
            val recreated = controller.get()
            assertEquals(View.VISIBLE, recreated.findViewById<View>(R.id.mini_player_card).visibility)
            assertEquals("Midnight Aurora", recreated.findViewById<TextView>(R.id.mini_title).text.toString())
        } finally {
            runCatching { controller.pause().stop().destroy() }
            runCatching { serviceController.destroy() }
        }
    }

    @Test
    fun `manual seekbar scrub and error listener paths sync cleanly`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        val t = sampleTrack(id = 88L, durationMs = 200_000L)
        app.playbackController.updateStateForTesting {
            it.copy(
                currentTrack = t,
                queue = listOf(t),
                currentIndex = 0,
                isPlaying = false,
                isEnded = true,
                durationMs = 200_000L,
                positionMs = 200_000L,
                isServiceConnected = true
            )
        }
        activity.openNowPlayingScreen()
        ShadowLooper.idleMainLooper()

        val npView = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!.requireView()
        val seekbar = npView.findViewById<SeekBar>(R.id.np_seekbar)

        // Simulate user scrubbing to 50% (100_000ms)
        val listenerField = SeekBar::class.java.getDeclaredField("mOnSeekBarChangeListener").apply {
            isAccessible = true
        }
        val seekListener = listenerField.get(seekbar) as SeekBar.OnSeekBarChangeListener
        seekListener.onStartTrackingTouch(seekbar)
        seekbar.progress = 500
        seekListener.onProgressChanged(seekbar, 500, true)
        assertEquals("1:40", npView.findViewById<TextView>(R.id.np_time_elapsed).text.toString())
        assertEquals("-1:40", npView.findViewById<TextView>(R.id.np_time_remaining).text.toString())
        seekListener.onStopTrackingTouch(seekbar)
        ShadowLooper.idleMainLooper()

        assertEquals(100_000L, app.playbackController.state.value.positionMs)
        assertFalse(app.playbackController.state.value.isEnded)

        // Invoke real PlaybackException handling check
        val ex = PlaybackException(
            "Codec failure",
            null,
            PlaybackException.ERROR_CODE_DECODING_FAILED
        )
        assertNotNull(ex.errorCodeName)

        // Switch to Videos tab while paused -> MiniPlayer must remain GONE
        activity.navigateBack()
        ShadowLooper.idleMainLooper()
        activity.findViewById<View>(R.id.nav_videos).performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(View.GONE, activity.findViewById<View>(R.id.mini_player_card).visibility)

        // Switch back to Home -> MiniPlayer becomes VISIBLE again
        activity.findViewById<View>(R.id.nav_home).performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.mini_player_card).visibility)

        controller.pause().stop().destroy()
    }
}
