package com.example

import android.app.Application
import android.content.ComponentName
import android.os.Binder
import android.view.View
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import com.example.domain.model.GamingProfile
import com.example.domain.model.Track
import com.example.gaming.AuroraEngineMode
import com.example.performance.ArtworkCache
import com.example.service.AuroraPlaybackService
import com.example.ui.adapter.TrackAdapter
import com.example.ui.equalizer.EqualizerFragment
import com.example.ui.glass.GlassChip
import com.example.ui.home.HomeFragment
import com.example.ui.player.NowPlayingFragment
import com.example.ui.settings.SettingsFragment
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AuroraUiRobolectricTest {

    private lateinit var app: Application

    @Before
    fun setupShadowService() {
        app = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app, AuroraPlaybackService::class.java),
            Binder()
        )
        runBlocking {
            (app as AuroraApplication).preferences.setGamingProfile(GamingProfile.OFF)
        }
    }

    @Test
    fun `navigate across 4 main tabs preserves home state and switches gaming mode`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        // HomeFragment is shown initially
        val homeFragment = activity.supportFragmentManager.findFragmentByTag("HOME")
        assertTrue(homeFragment is HomeFragment && homeFragment.isVisible)

        // Switch gaming mode via Control Center (no duplicate badge in Home header)
        activity.findViewById<View>(R.id.btn_home_control_center).performClick()
        ShadowLooper.idleMainLooper()
        val ccSheet = activity.supportFragmentManager
            .findFragmentByTag(com.example.ui.control.AuroraControlCenterSheet.TAG) as com.example.ui.control.AuroraControlCenterSheet
        val extremeChip = ccSheet.requireView().findViewById<GlassChip>(R.id.cc_chip_extreme)
        assertNotNull(extremeChip)
        assertTrue(extremeChip.performClick())
        ShadowLooper.idleMainLooper()
        assertEquals(
            AuroraEngineMode.GAMING_EXTREME,
            (app as AuroraApplication).gamingEngine.engineSpec.value.mode
        )
        ccSheet.dismissAllowingStateLoss()
        ShadowLooper.idleMainLooper()

        // Navigate to Library
        activity.findViewById<View>(R.id.nav_library).performClick()
        ShadowLooper.idleMainLooper()
        assertTrue(activity.supportFragmentManager.findFragmentByTag("LIBRARY")?.isVisible == true)

        // Navigate to Playlists and open Create dialog
        activity.findViewById<View>(R.id.nav_playlists).performClick()
        ShadowLooper.idleMainLooper()
        assertTrue(activity.supportFragmentManager.findFragmentByTag("PLAYLISTS")?.isVisible == true)
        activity.findViewById<View>(R.id.btn_create_playlist).performClick()
        ShadowLooper.idleMainLooper()

        // Navigate to Search
        activity.findViewById<View>(R.id.nav_search).performClick()
        ShadowLooper.idleMainLooper()
        assertTrue(activity.supportFragmentManager.findFragmentByTag("SEARCH")?.isVisible == true)

        // Pressing system Back from a secondary tab returns to Home and preserves instance
        activity.onBackPressedDispatcher.onBackPressed()
        ShadowLooper.idleMainLooper()
        val restoredHome = activity.supportFragmentManager.findFragmentByTag("HOME")
        assertTrue(restoredHome?.isVisible == true)
        assertSame(homeFragment, restoredHome)

        // Navigate to Settings via top-right Home settings button (no bottom settings tab)
        activity.findViewById<View>(R.id.btn_home_settings).performClick()
        ShadowLooper.idleMainLooper()
        assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is SettingsFragment)
        controller.pause().stop().destroy()
    }

    @Test
    fun `track adapter binds metadata cleanly in recyclerview`() {
        val cache = ArtworkCache(app)
        val tracks = listOf(
            Track(
                id = 1L,
                contentUri = "content://media/external/audio/media/1",
                title = "Aurora Horizon",
                artist = "Synth Lab",
                album = "Midnight Drift",
                albumId = 10L,
                durationMs = 195_000L,
                folderPath = "/Music",
                folderName = "Music",
                genre = "Electronic",
                dateAddedSec = 1700000000L,
                mimeType = "audio/mpeg",
                sizeBytes = 4_200_000L
            )
        )
        val adapter = TrackAdapter(
            artworkCache = cache,
            onTrackClick = { _, _ -> },
            onToggleFavorite = {},
            onPlayNext = {},
            onAddToPlaylist = {}
        )
        adapter.submitList(tracks)
        assertEquals(1, adapter.itemCount)

        val themedContext = android.view.ContextThemeWrapper(app, R.style.Theme_AuroraMusic)
        val rv = RecyclerView(themedContext).apply {
            layoutManager = androidx.recyclerview.widget.LinearLayoutManager(themedContext)
        }
        val holder = adapter.onCreateViewHolder(rv, 0)
        adapter.onBindViewHolder(holder, 0)
        val titleView = holder.itemView.findViewById<TextView>(R.id.track_title)
        assertEquals("Aurora Horizon", titleView.text.toString())
    }

    @Test
    fun `now playing honors gaming extreme minimal UI and equalizer opens cleanly`() {
        val auroraApp = app as AuroraApplication
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        // Open Equalizer screen
        activity.openEqualizerScreen()
        ShadowLooper.idleMainLooper()
        val eqFrag = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
        assertTrue(eqFrag is EqualizerFragment)
        assertNotNull(eqFrag!!.requireView().findViewById<TextView>(R.id.eq_active_preset_label))

        // Return and open NowPlaying
        activity.navigateBack()
        ShadowLooper.idleMainLooper()
        activity.openNowPlayingScreen()
        ShadowLooper.idleMainLooper()
        val npFrag = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
        assertTrue(npFrag is NowPlayingFragment)
        assertNotNull((npFrag as NowPlayingFragment).requireView().findViewById<TextView>(R.id.np_time_remaining))

        // Open Quick Audio sheet from Now Playing bottom bar and verify controls
        val audioSheetBtn = npFrag.requireView().findViewById<View>(R.id.btn_np_audio)
        assertNotNull(audioSheetBtn)
        assertEquals(AuroraEngineMode.PREMIUM_MODE, auroraApp.gamingEngine.engineSpec.value.mode)
        assertTrue(audioSheetBtn.performClick())
        ShadowLooper.idleMainLooper()
        val sheetDialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertNotNull(sheetDialog)
        assertEquals("100%", sheetDialog!!.findViewById<TextView>(R.id.np_sheet_volume_value).text.toString())
        sheetDialog.dismiss()
        ShadowLooper.idleMainLooper()

        // Switch to Gaming Extreme via Control Center and verify minimal controls (artwork + audio sheet hidden)
        npFrag.requireView().findViewById<View>(R.id.btn_np_control_center).performClick()
        ShadowLooper.idleMainLooper()
        val ccSheet = activity.supportFragmentManager
            .findFragmentByTag(com.example.ui.control.AuroraControlCenterSheet.TAG) as com.example.ui.control.AuroraControlCenterSheet
        assertTrue(ccSheet.requireView().findViewById<GlassChip>(R.id.cc_chip_extreme).performClick())
        ShadowLooper.idleMainLooper()
        ccSheet.dismissAllowingStateLoss()
        ShadowLooper.idleMainLooper()

        assertEquals(AuroraEngineMode.GAMING_EXTREME, auroraApp.gamingEngine.engineSpec.value.mode)
        assertEquals(View.GONE, npFrag.requireView().findViewById<View>(R.id.np_artwork_frame).visibility)
        assertEquals(View.GONE, npFrag.requireView().findViewById<View>(R.id.btn_np_audio).visibility)
        controller.pause().stop().destroy()
    }

    @Test
    fun `stereo balance processor passes centered pcm unchanged forces bypass in gaming extreme and attenuates when panned`() {
        val processor = com.example.playback.StereoBalanceAudioProcessor()
        val pcmStereo = androidx.media3.common.audio.AudioProcessor.AudioFormat(
            44100,
            2,
            androidx.media3.common.C.ENCODING_PCM_16BIT
        )
        // Forced bypass (Gaming Extreme) -> NOT_SET / inactive
        processor.setForcedBypass(true)
        assertEquals(
            androidx.media3.common.audio.AudioProcessor.AudioFormat.NOT_SET,
            processor.configure(pcmStereo)
        )
        processor.flush()
        assertFalse(processor.isActive)

        // Centered -> accepts PCM_16BIT stereo for instant mid-track panning with bit-for-bit passthrough
        processor.setForcedBypass(false)
        processor.setBalance(0f)
        val configuredCentered = processor.configure(pcmStereo)
        assertEquals(2, configuredCentered.channelCount)
        processor.flush()
        assertTrue(processor.isActive)

        val passthroughIn = java.nio.ByteBuffer.allocateDirect(4).order(java.nio.ByteOrder.nativeOrder())
        passthroughIn.putShort(12345)
        passthroughIn.putShort(-6789)
        passthroughIn.flip()
        processor.queueInput(passthroughIn)
        val passthroughOut = processor.output.order(java.nio.ByteOrder.nativeOrder())
        assertEquals(12345.toShort(), passthroughOut.short)
        assertEquals((-6789).toShort(), passthroughOut.short)

        // Full right (+1.0f) -> attenuates left channel without reconfiguring ExoPlayer
        processor.setBalance(1.0f)
        val input = java.nio.ByteBuffer.allocateDirect(4).order(java.nio.ByteOrder.nativeOrder())
        input.putShort(10000)
        input.putShort(10000)
        input.flip()
        processor.queueInput(input)
        val out = processor.output.order(java.nio.ByteOrder.nativeOrder())
        assertEquals(0.toShort(), out.short)
        assertEquals(10000.toShort(), out.short)
    }
}
