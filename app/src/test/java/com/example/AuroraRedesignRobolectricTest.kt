package com.example

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.drawable.RippleDrawable
import android.os.Binder
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import com.example.domain.model.GamingProfile
import com.example.domain.model.ThemePreference
import com.example.domain.model.Track
import com.example.gaming.AuroraEngineMode
import com.example.performance.ArtworkCache
import com.example.presentation.LibrarySortOrder
import com.example.presentation.LibrarySourceFilter
import com.example.presentation.MainViewModel
import com.example.service.AuroraPlaybackService
import com.example.ui.adapter.QueueAdapter
import com.example.ui.adapter.TrackAdapter
import com.example.ui.control.AuroraControlCenterSheet
import com.example.ui.equalizer.EqualizerFragment
import com.example.ui.equalizer.FrequencyCurveView
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.AuroraTrackRow
import com.example.ui.glass.GlassButton
import com.example.ui.glass.GlassCard
import com.example.ui.glass.GlassChip
import com.example.ui.glass.GlassIconButton
import com.example.ui.glass.GlassMiniPlayer
import com.example.ui.glass.GlassNavigationBar
import com.example.ui.glass.GlassSlider
import com.example.ui.glass.GlassSwitch
import com.example.ui.glass.GlassVisualState
import com.example.ui.library.LibraryFragment
import com.example.ui.playlists.PlaylistsFragment
import com.example.ui.search.SearchFragment
import com.example.ui.settings.SettingsCategoryFragment
import com.example.ui.settings.SettingsFragment
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AuroraRedesignRobolectricTest {

    private lateinit var app: AuroraApplication

    @Before
    fun setupShadowService() {
        app = ApplicationProvider.getApplicationContext() as AuroraApplication
        Shadows.shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app as Application, AuroraPlaybackService::class.java),
            Binder()
        )
        runBlocking {
            app.preferences.setGamingProfile(GamingProfile.OFF)
            app.preferences.setUiBrightness(1.0f)
        }
    }

    @Test
    fun `reusable liquid glass components handle all states and tiers`() {
        val themed = ContextThemeWrapper(app, R.style.Theme_AuroraMusic)

        val card = GlassCard(themed)
        card.isSelected = true
        assertEquals(GlassVisualState.SELECTED, card.visualState)
        card.setErrorState(true)
        assertEquals(GlassVisualState.ERROR, card.visualState)
        card.isEnabled = false
        assertEquals(GlassVisualState.DISABLED, card.visualState)
        assertEquals(0.55f, card.alpha, 0.01f)
        card.isEnabled = true
        card.glassTier = AuroraGlassTier.GAMING_EXTREME
        assertNotNull(card.background)

        val button = GlassButton(themed).apply {
            setText("Reproducir")
            setIcon(R.drawable.ic_play)
        }
        button.setLoading(true)
        assertEquals(GlassVisualState.LOADING, button.visualState)
        button.setLoading(false)
        button.isSelected = true
        assertEquals(GlassVisualState.SELECTED, button.visualState)
        button.isEnabled = false
        assertEquals(0.5f, button.alpha, 0.01f)

        val iconBtn = GlassIconButton(themed)
        assertTrue(iconBtn.minimumWidth >= 48)
        iconBtn.isSelected = true
        assertEquals(GlassVisualState.SELECTED, iconBtn.visualState)

        val chip = GlassChip(themed).apply {
            setLabel("Gaming")
            setIcon(R.drawable.ic_bolt)
        }
        assertEquals("Gaming", chip.getLabel().toString())
        chip.isSelected = true
        assertEquals(GlassVisualState.SELECTED, chip.visualState)

        val slider = GlassSlider(themed)
        slider.isEnabled = false
        assertEquals(0.45f, slider.alpha, 0.01f)

        val switch = GlassSwitch(themed)
        switch.isChecked = true
        assertTrue(switch.isChecked)

        val navBar = GlassNavigationBar(themed)
        navBar.glassTier = AuroraGlassTier.GAMING_EXTREME
        assertNotNull(navBar.background)

        val miniPlayer = GlassMiniPlayer(themed)
        miniPlayer.glassTier = AuroraGlassTier.GAMING_BALANCED
        assertNotNull(miniPlayer.background)
    }

    @Test
    fun `control center sheet opens switches gaming profile and updates ui brightness`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        activity.findViewById<View>(R.id.btn_home_control_center).performClick()
        ShadowLooper.idleMainLooper()

        val sheet = activity.supportFragmentManager
            .findFragmentByTag(AuroraControlCenterSheet.TAG) as? AuroraControlCenterSheet
        assertNotNull(sheet)
        val sheetView = sheet!!.requireView()

        assertNotNull(sheetView.findViewById<View>(R.id.cc_artwork))
        assertNotNull(sheetView.findViewById<View>(R.id.cc_sleep_15))
        assertNotNull(sheetView.findViewById<View>(R.id.cc_sleep_track_end))
        assertNotNull(sheetView.findViewById<View>(R.id.cc_sleep_off))

        val extremeChip = sheetView.findViewById<GlassChip>(R.id.cc_chip_extreme)
        extremeChip.performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(AuroraEngineMode.GAMING_EXTREME, app.gamingEngine.engineSpec.value.mode)

        val brightnessSlider = sheetView.findViewById<SeekBar>(R.id.cc_slider_brightness)
        brightnessSlider.progress = 10
        val vm = ViewModelProvider(activity)[MainViewModel::class.java]
        vm.setUiBrightness(0.70f)
        val overlay = activity.findViewById<View>(R.id.ui_brightness_overlay)
        val deadline = System.currentTimeMillis() + 1_500L
        while (overlay.alpha < 0.28f && System.currentTimeMillis() < deadline) {
            Thread.sleep(15L)
            ShadowLooper.idleMainLooper()
        }
        assertEquals(0.30f, overlay.alpha, 0.02f)

        sheet.dismissAllowingStateLoss()
        ShadowLooper.idleMainLooper()
        controller.pause().stop().destroy()
    }

    @Test
    fun `home quick shortcuts navigate to search and library folders and favorites`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        activity.findViewById<View>(R.id.btn_home_search_quick).performClick()
        ShadowLooper.idleMainLooper()
        assertTrue(activity.supportFragmentManager.findFragmentByTag("SEARCH")?.isVisible == true)

        activity.findViewById<View>(R.id.nav_home).performClick()
        ShadowLooper.idleMainLooper()
        activity.findViewById<View>(R.id.btn_home_folders).performClick()
        ShadowLooper.idleMainLooper()
        assertTrue(activity.supportFragmentManager.findFragmentByTag("LIBRARY")?.isVisible == true)

        activity.findViewById<View>(R.id.nav_home).performClick()
        ShadowLooper.idleMainLooper()
        activity.findViewById<View>(R.id.btn_home_favorites).performClick()
        ShadowLooper.idleMainLooper()
        assertTrue(activity.supportFragmentManager.findFragmentByTag("LIBRARY")?.isVisible == true)

        controller.pause().stop().destroy()
    }

    @Test
    fun `library viewmodel transforms sorting source filters and 6 tabs plus batch bar`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val vm = ViewModelProvider(activity)[MainViewModel::class.java]
        ShadowLooper.idleMainLooper()

        val sample = listOf(
            Track(
                id = 1L,
                contentUri = "content://media/external/audio/media/1",
                title = "Zeta Echo",
                artist = "Beta Artist",
                album = "Album B",
                albumId = 1L,
                durationMs = 120_000L,
                folderPath = "/Music",
                folderName = "Music",
                genre = "Electronic",
                dateAddedSec = 100L,
                mimeType = "audio/mpeg",
                sizeBytes = 1000L,
                isSafSource = false
            ),
            Track(
                id = 2L,
                contentUri = "content://com.android.externalstorage.documents/tree/primary%3AMusic/document/2",
                title = "Alpha Pulse",
                artist = "Alpha Artist",
                album = "Album A",
                albumId = 2L,
                durationMs = 240_000L,
                folderPath = "saf://tree",
                folderName = "SAF Music",
                genre = "Synth",
                dateAddedSec = 200L,
                mimeType = "audio/flac",
                sizeBytes = 5000L,
                isSafSource = true
            )
        )

        val sortedTitle = vm.applyLibraryTransform(
            sample,
            sortOrder = LibrarySortOrder.TITLE_ASC,
            sourceFilter = LibrarySourceFilter.ALL,
            query = ""
        )
        assertEquals(listOf("Alpha Pulse", "Zeta Echo"), sortedTitle.map { it.title })

        val onlySaf = vm.applyLibraryTransform(
            sample,
            sortOrder = LibrarySortOrder.RECENT,
            sourceFilter = LibrarySourceFilter.SAF,
            query = ""
        )
        assertEquals(1, onlySaf.size)
        assertEquals("Alpha Pulse", onlySaf.first().title)

        val byQuery = vm.applyLibraryTransform(
            sample,
            sortOrder = LibrarySortOrder.DURATION_DESC,
            sourceFilter = LibrarySourceFilter.ALL,
            query = "zeta"
        )
        assertEquals(1, byQuery.size)
        assertEquals("Zeta Echo", byQuery.first().title)

        activity.findViewById<View>(R.id.nav_library).performClick()
        ShadowLooper.idleMainLooper()

        val libFrag = activity.supportFragmentManager.findFragmentByTag("LIBRARY") as LibraryFragment
        val libRoot = libFrag.requireView()
        val batchBar = libRoot.findViewById<View>(R.id.library_batch_bar)
        assertEquals(View.GONE, batchBar.visibility)

        libFrag.toggleMultiSelectMode()
        ShadowLooper.idleMainLooper()
        assertEquals(View.VISIBLE, batchBar.visibility)

        listOf(
            R.id.tab_all,
            R.id.tab_songs,
            R.id.tab_albums,
            R.id.tab_artists,
            R.id.tab_folders,
            R.id.tab_favorites
        ).forEach { tabId ->
            libRoot.findViewById<View>(tabId).performClick()
            ShadowLooper.idleMainLooper()
        }

        controller.pause().stop().destroy()
    }

    @Test
    fun `playlists uses 2 column grid and search exposes grouped filter chips`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        activity.findViewById<View>(R.id.nav_playlists).performClick()
        ShadowLooper.idleMainLooper()
        val playlistsFrag = activity.supportFragmentManager.findFragmentByTag("PLAYLISTS") as PlaylistsFragment
        val rvPlaylists = playlistsFrag.requireView().findViewById<RecyclerView>(R.id.rv_playlists)
        assertTrue(rvPlaylists.layoutManager is GridLayoutManager)
        assertTrue((rvPlaylists.layoutManager as GridLayoutManager).spanCount >= 2)

        activity.findViewById<View>(R.id.nav_search).performClick()
        ShadowLooper.idleMainLooper()
        val searchFrag = activity.supportFragmentManager.findFragmentByTag("SEARCH") as SearchFragment
        val searchRoot = searchFrag.requireView()

        val allChip = searchRoot.findViewById<GlassChip>(R.id.chip_search_all)
        val tracksChip = searchRoot.findViewById<GlassChip>(R.id.chip_search_tracks)
        val albumsChip = searchRoot.findViewById<GlassChip>(R.id.chip_search_albums)
        val artistsChip = searchRoot.findViewById<GlassChip>(R.id.chip_search_artists)
        val playlistsChip = searchRoot.findViewById<GlassChip>(R.id.chip_search_playlists)
        assertTrue(allChip.isSelected)

        tracksChip.performClick()
        ShadowLooper.idleMainLooper()
        assertTrue(tracksChip.isSelected)
        assertFalse(allChip.isSelected)

        albumsChip.performClick()
        artistsChip.performClick()
        playlistsChip.performClick()
        ShadowLooper.idleMainLooper()
        assertTrue(playlistsChip.isSelected)

        controller.pause().stop().destroy()
    }

    @Test
    fun `equalizer curve view updates and reset equalizer clears bands and balance`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val vm = ViewModelProvider(activity)[MainViewModel::class.java]
        ShadowLooper.idleMainLooper()

        vm.setEqBandLevel(0, 600)
        vm.setBassBoost(700)
        vm.setVirtualizer(500)
        vm.setBalance(0.5f)
        ShadowLooper.idleMainLooper()

        assertEquals(600, vm.eqState.value.bandLevelsMb[0])
        assertEquals(700, vm.eqState.value.bassBoostStrength)
        assertEquals(0.5f, vm.eqState.value.balance, 0.01f)

        activity.openEqualizerScreen()
        ShadowLooper.idleMainLooper()
        val eqFrag = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as EqualizerFragment
        val curve = eqFrag.requireView().findViewById<FrequencyCurveView>(R.id.eq_frequency_curve)
        assertNotNull(curve)
        assertNotNull(eqFrag.requireView().findViewById<TextView>(R.id.eq_active_preset_label))

        eqFrag.requireView().findViewById<View>(R.id.btn_eq_reset).performClick()
        ShadowLooper.idleMainLooper()

        assertEquals("flat", vm.eqState.value.activePresetId)
        assertTrue(vm.eqState.value.bandLevelsMb.all { it == 0 })
        assertEquals(0, vm.eqState.value.bassBoostStrength)
        assertEquals(0, vm.eqState.value.virtualizerStrength)
        assertEquals(0f, vm.eqState.value.balance, 0.001f)

        controller.pause().stop().destroy()
    }

    @Test
    fun `settings displays 10 ordered categories and category subscreens work cleanly`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        activity.findViewById<View>(R.id.btn_home_settings).performClick()
        ShadowLooper.idleMainLooper()

        val settings = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as SettingsFragment
        val root = settings.requireView()

        val sections = listOf(
            R.id.settings_group_interface,
            R.id.settings_group_audio,
            R.id.settings_group_performance,
            R.id.settings_group_system
        )
        sections.forEach { id ->
            val group = root.findViewById<View>(id)
            assertNotNull("Missing settings section id=$id", group)
            assertEquals(View.VISIBLE, group.visibility)
        }

        val categories = listOf(
            R.id.settings_cat_appearance,
            R.id.settings_cat_playback,
            R.id.settings_cat_audio,
            R.id.settings_cat_equalizer,
            R.id.settings_cat_gaming,
            R.id.settings_cat_library,
            R.id.settings_cat_notifications,
            R.id.settings_cat_performance,
            R.id.settings_cat_storage,
            R.id.settings_cat_about
        )
        categories.forEach { id ->
            assertNotNull("Missing settings category id=$id", root.findViewById<View>(id))
        }

        // Open About category
        root.findViewById<View>(R.id.settings_cat_about).performClick()
        ShadowLooper.idleMainLooper()
        val aboutCat = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as SettingsCategoryFragment
        val aboutText = aboutCat.requireView().findViewById<TextView>(R.id.settings_about_hardware).text.toString()
        assertTrue(aboutText.contains("AURORA 1.0.0"))

        // Back -> open Performance category & clear artwork cache
        activity.navigateBack()
        ShadowLooper.idleMainLooper()
        settings.requireView().findViewById<View>(R.id.settings_cat_performance).performClick()
        ShadowLooper.idleMainLooper()
        val perfCat = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as SettingsCategoryFragment
        perfCat.requireView().findViewById<View>(R.id.btn_clear_artwork_cache).performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(0, app.artworkCache.cachedCount())

        // Back -> open Equalizer directly from category 4
        activity.navigateBack()
        ShadowLooper.idleMainLooper()
        settings.requireView().findViewById<View>(R.id.settings_cat_equalizer).performClick()
        ShadowLooper.idleMainLooper()
        assertTrue(activity.supportFragmentManager.findFragmentById(R.id.fragment_container) is EqualizerFragment)

        controller.pause().stop().destroy()
    }

    @Test
    fun `queue adapter and track adapter multiselect bind properly`() {
        val cache = ArtworkCache(app)
        val themed = ContextThemeWrapper(app, R.style.Theme_AuroraMusic)
        val track = Track(
            id = 99L,
            contentUri = "content://media/external/audio/media/99",
            title = "Neon Horizon",
            artist = "Aurora Synth",
            album = "Liquid Glass",
            albumId = 5L,
            durationMs = 180_000L,
            folderPath = "/Music",
            folderName = "Music",
            genre = "Synth",
            dateAddedSec = 10L,
            mimeType = "audio/mpeg",
            sizeBytes = 3_500_000L
        )

        val trackAdapter = TrackAdapter(
            artworkCache = cache,
            onTrackClick = { _, _ -> },
            onToggleFavorite = {},
            onPlayNext = {},
            onAddToPlaylist = {}
        ).apply {
            selectionMode = true
            selectedUris = setOf(track.contentUri)
        }
        trackAdapter.submitList(listOf(track))
        val rvTracks = RecyclerView(themed).apply { layoutManager = LinearLayoutManager(themed) }
        val trackHolder = trackAdapter.onCreateViewHolder(rvTracks, 0)
        trackAdapter.onBindViewHolder(trackHolder, 0)
        val row = trackHolder.itemView as AuroraTrackRow
        assertTrue(row.isSelected)

        var dragStarted = false
        val queueAdapter = QueueAdapter(
            onSelectIndex = {},
            onMoveUp = {},
            onMoveDown = {},
            onRemove = {},
            onStartDrag = { dragStarted = true },
            artworkCache = cache
        )
        queueAdapter.submitList(listOf(track))
        val rvQueue = RecyclerView(themed).apply { layoutManager = LinearLayoutManager(themed) }
        val qHolder = queueAdapter.onCreateViewHolder(rvQueue, 0)
        queueAdapter.onBindViewHolder(qHolder, 0)
        assertNotNull(qHolder.itemView.findViewById<View>(R.id.queue_artwork))
        assertNotNull(qHolder.itemView.findViewById<View>(R.id.queue_drag_handle))
        assertFalse(dragStarted)
    }

    @Test
    fun `preferences persist uiBrightness and theme cleanly`() = runBlocking {
        app.preferences.setUiBrightness(0.65f)
        app.preferences.setThemePreference(ThemePreference.LIGHT)
        val snap = app.preferences.getSnapshot()
        assertEquals(0.65f, snap.uiBrightness, 0.01f)
        assertEquals(ThemePreference.LIGHT, snap.themePreference)

        // Restore defaults for other tests
        app.preferences.setUiBrightness(1.0f)
        app.preferences.setThemePreference(ThemePreference.DARK)
    }

    @Test
    @Config(qualifiers = "w360dp-h760dp-xhdpi")
    fun `360dp galaxy a10 layout bounds have zero horizontal clipping on home now playing library and control center`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        val widthPx = activity.resources.displayMetrics.widthPixels
        val heightPx = activity.resources.displayMetrics.heightPixels

        fun forceLayoutAndAssertInsideScreen(root: View, vararg viewIds: Int) {
            root.measure(
                View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.AT_MOST)
            )
            root.layout(0, 0, root.measuredWidth, root.measuredHeight)
            viewIds.forEach { id ->
                val child = root.findViewById<View>(id)
                val name = root.resources.getResourceEntryName(id)
                assertNotNull("Expected view $name", child)
                if (child.isShown) {
                    val loc = IntArray(2)
                    val rootLoc = IntArray(2)
                    child.getLocationOnScreen(loc)
                    root.getLocationOnScreen(rootLoc)
                    val relLeft = loc[0] - rootLoc[0]
                    val relRight = relLeft + child.width
                    assertTrue("View $name width=${child.width} must be > 0", child.width > 0)
                    assertTrue("View $name left=$relLeft < 0", relLeft >= 0)
                    assertTrue("View $name right=$relRight > screen=$widthPx", relRight <= widthPx)
                }
            }
        }

        // 1. Home header (consolidated without duplicate gaming badge) + permission card buttons
        val homeView = activity.supportFragmentManager.findFragmentByTag("HOME")!!.requireView()
        forceLayoutAndAssertInsideScreen(
            homeView,
            R.id.home_header,
            R.id.btn_home_control_center,
            R.id.btn_home_settings,
            R.id.btn_grant_audio,
            R.id.btn_pick_saf_home
        )

        // Mini-player quick favorite toggle is wired
        assertNotNull(activity.findViewById<View>(R.id.mini_favorite))

        // 2. Control Center sheet (consolidated sleep timer + focused utility row)
        activity.findViewById<View>(R.id.btn_home_control_center).performClick()
        ShadowLooper.idleMainLooper()
        val ccSheet = activity.supportFragmentManager
            .findFragmentByTag(AuroraControlCenterSheet.TAG) as AuroraControlCenterSheet
        forceLayoutAndAssertInsideScreen(
            ccSheet.requireView(),
            R.id.cc_track_title,
            R.id.cc_btn_prev,
            R.id.cc_btn_play_pause,
            R.id.cc_btn_next,
            R.id.cc_sleep_status,
            R.id.cc_sleep_track_end,
            R.id.cc_sleep_off,
            R.id.cc_chip_eq,
            R.id.cc_btn_personalize,
            R.id.cc_btn_settings
        )
        ccSheet.dismissAllowingStateLoss()
        ShadowLooper.idleMainLooper()

        // 3. Library header icons & unified play/shuffle + utility strip
        activity.findViewById<View>(R.id.nav_library).performClick()
        ShadowLooper.idleMainLooper()
        val libView = activity.supportFragmentManager.findFragmentByTag("LIBRARY")!!.requireView()
        libView.findViewById<View>(R.id.library_actions_bar).visibility = View.VISIBLE
        forceLayoutAndAssertInsideScreen(
            libView,
            R.id.library_title,
            R.id.btn_library_search,
            R.id.btn_library_sort,
            R.id.btn_library_more,
            R.id.btn_library_play_all,
            R.id.btn_library_shuffle_all
        )

        // 4. Playlists header & bottom CTA button
        activity.findViewById<View>(R.id.nav_playlists).performClick()
        ShadowLooper.idleMainLooper()
        val plView = activity.supportFragmentManager.findFragmentByTag("PLAYLISTS")!!.requireView()
        forceLayoutAndAssertInsideScreen(
            plView,
            R.id.playlists_subtitle,
            R.id.btn_create_playlist
        )

        // 5. Settings sectioned layout bounds
        activity.openSettingsScreen()
        ShadowLooper.idleMainLooper()
        val settingsView = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!.requireView()
        forceLayoutAndAssertInsideScreen(
            settingsView,
            R.id.settings_group_interface,
            R.id.settings_group_audio,
            R.id.settings_group_performance,
            R.id.settings_group_system,
            R.id.settings_cat_appearance,
            R.id.settings_cat_equalizer,
            R.id.settings_cat_gaming
        )

        // 6. Now Playing transport controls, favorite/queue & bottom dock
        activity.openNowPlayingScreen()
        ShadowLooper.idleMainLooper()
        val npFrag = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!
        val npView = npFrag.requireView()
        forceLayoutAndAssertInsideScreen(
            npView,
            R.id.btn_np_close,
            R.id.btn_np_favorite,
            R.id.btn_np_queue,
            R.id.np_artwork_frame,
            R.id.np_artwork,
            R.id.np_format_badge,
            R.id.np_speed_badge,
            R.id.btn_np_shuffle,
            R.id.btn_np_prev,
            R.id.btn_np_play_pause,
            R.id.btn_np_next,
            R.id.btn_np_repeat,
            R.id.btn_np_eq,
            R.id.btn_np_timer,
            R.id.btn_np_audio,
            R.id.btn_np_control_center
        )
        assertEquals("1.0x", npView.findViewById<TextView>(R.id.np_speed_badge).text.toString())

        // Verify Now Playing fits cleanly above the fold on 360x760dp (no vertical clipping of primary controls)
        npView.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
        )
        npView.layout(0, 0, widthPx, heightPx)
        val bottomDock = npView.findViewById<View>(R.id.np_bottom_actions)
        val dockLoc = IntArray(2)
        val npRootLoc = IntArray(2)
        bottomDock.getLocationOnScreen(dockLoc)
        npView.getLocationOnScreen(npRootLoc)
        val relBottom = (dockLoc[1] - npRootLoc[1]) + bottomDock.height
        assertTrue(
            "Now Playing bottom actions ($relBottom px) must fit inside $heightPx px viewport",
            relBottom in 1..heightPx
        )

        // 7. Equalizer screen bounds
        npView.findViewById<View>(R.id.np_format_badge).performClick()
        ShadowLooper.idleMainLooper()
        val eqFrag = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
        assertTrue(eqFrag is EqualizerFragment)
        forceLayoutAndAssertInsideScreen(
            eqFrag!!.requireView(),
            R.id.btn_eq_back,
            R.id.btn_eq_reset,
            R.id.switch_eq_enabled,
            R.id.eq_frequency_curve,
            R.id.eq_effects_card
        )

        controller.pause().stop().destroy()
    }

    @Test
    fun `playback service boots with notification provider and gaming-aware media session`() {
        val serviceController = Robolectric.buildService(AuroraPlaybackService::class.java).create()
        val service = serviceController.get()
        ShadowLooper.idleMainLooper()

        assertNotNull(service)
        assertEquals(AuroraEngineMode.PREMIUM_MODE, app.gamingEngine.engineSpec.value.mode)

        // Verify embedded cover art is downsampled and decoded in RGB_565 for low-RAM notification safety
        val largeBitmap = Bitmap.createBitmap(1200, 1200, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.BLUE)
        }
        val stream = ByteArrayOutputStream()
        largeBitmap.compress(Bitmap.CompressFormat.JPEG, 90, stream)
        largeBitmap.recycle()

        val sampled = service.decodeSampledNotificationBitmap(
            data = stream.toByteArray(),
            targetPx = 192,
            preferRgb565 = true
        )
        assertNotNull(sampled)
        assertTrue("Sampled width=${sampled!!.width} should be <= 192", sampled.width <= 192)
        assertTrue("Sampled height=${sampled.height} should be <= 192", sampled.height <= 192)
        assertEquals(Bitmap.Config.RGB_565, sampled.config)
        sampled.recycle()

        serviceController.destroy()
        ShadowLooper.idleMainLooper()
    }

    @Test
    fun `light theme applies crisp readable ink colors without inflation errors`() {
        runBlocking { app.preferences.setThemePreference(ThemePreference.LIGHT) }
        try {
            val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
            val activity = controller.get()
            ShadowLooper.idleMainLooper()

            val navHomeLabel = activity.findViewById<TextView>(R.id.nav_home_label)
            val heroTitle = activity.supportFragmentManager
                .findFragmentByTag("HOME")!!
                .requireView()
                .findViewById<TextView>(R.id.home_hero_title)

            assertEquals(0xFF0F172A.toInt(), navHomeLabel.currentTextColor)
            assertEquals(0xFF0F172A.toInt(), heroTitle.currentTextColor)

            controller.pause().stop().destroy()
        } finally {
            runBlocking { app.preferences.setThemePreference(ThemePreference.DARK) }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h760dp-xhdpi")
    fun `horizontal glass cards and track rows preserve non zero widths at 360dp`() {
        val themed = ContextThemeWrapper(app, R.style.Theme_AuroraMusic)
        val widthPx = themed.resources.displayMetrics.widthPixels

        val track = Track(
            id = 101L,
            contentUri = "content://media/external/audio/media/101",
            title = "Midnight Glass Symphony",
            artist = "Aurora Studio",
            album = "Prism Sessions",
            albumId = 12L,
            durationMs = 215_000L,
            folderPath = "/Music/Prism",
            folderName = "Prism",
            genre = "Ambient",
            dateAddedSec = 500L,
            mimeType = "audio/flac",
            sizeBytes = 12_000_000L
        )

        val adapter = TrackAdapter(
            artworkCache = ArtworkCache(app),
            onTrackClick = { _, _ -> },
            onToggleFavorite = {},
            onPlayNext = {},
            onAddToPlaylist = {},
            onGoToAlbum = {},
            onGoToArtist = {}
        )
        adapter.submitList(listOf(track))
        val rv = RecyclerView(themed).apply { layoutManager = LinearLayoutManager(themed) }
        val holder = adapter.onCreateViewHolder(rv, 0)
        adapter.onBindViewHolder(holder, 0)

        val row = holder.itemView as AuroraTrackRow
        assertEquals(LinearLayout.HORIZONTAL, row.orientation)
        row.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        row.layout(0, 0, row.measuredWidth, row.measuredHeight)

        val titleView = row.findViewById<TextView>(R.id.track_title)
        val subtitleView = row.findViewById<TextView>(R.id.track_subtitle)
        val durationView = row.findViewById<TextView>(R.id.track_duration)
        assertTrue("track_title width=${titleView.width} must be > 0", titleView.width > 0)
        assertTrue("track_subtitle width=${subtitleView.width} must be > 0", subtitleView.width > 0)
        assertTrue("track_duration width=${durationView.width} must be > 0", durationView.width > 0)
        assertEquals("Midnight Glass Symphony", titleView.text.toString())
        assertEquals("3:35", durationView.text.toString())
        assertTrue(row.right <= widthPx)

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        // Home horizontal cards must remain HORIZONTAL with visible non-zero width children
        val homeView = activity.supportFragmentManager.findFragmentByTag("HOME")!!.requireView()
        homeView.findViewById<View>(R.id.home_quick_access_row).visibility = View.VISIBLE
        homeView.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(themed.resources.displayMetrics.heightPixels, View.MeasureSpec.AT_MOST)
        )
        homeView.layout(0, 0, homeView.measuredWidth, homeView.measuredHeight)

        val favCard = homeView.findViewById<GlassCard>(R.id.btn_home_favorites)
        val folderCard = homeView.findViewById<GlassCard>(R.id.btn_home_folders)
        val searchQuickCard = homeView.findViewById<GlassCard>(R.id.btn_home_search_quick)
        assertEquals(LinearLayout.HORIZONTAL, favCard.orientation)
        assertEquals(LinearLayout.HORIZONTAL, folderCard.orientation)
        assertEquals(LinearLayout.HORIZONTAL, searchQuickCard.orientation)
        assertTrue(searchQuickCard.getChildAt(1).width > 0)
        assertTrue(homeView.findViewById<View>(R.id.home_favorites_count).width > 0)
        assertTrue(homeView.findViewById<View>(R.id.home_folders_count).width > 0)

        // Playlists contextual empty card visible when 0 playlists
        activity.findViewById<View>(R.id.nav_playlists).performClick()
        ShadowLooper.idleMainLooper()
        val plView = activity.supportFragmentManager.findFragmentByTag("PLAYLISTS")!!.requireView()
        assertEquals(View.VISIBLE, plView.findViewById<View>(R.id.playlists_empty_card).visibility)
        assertEquals(View.VISIBLE, plView.findViewById<View>(R.id.btn_create_first_playlist).visibility)

        // Search contextual empty card & horizontal search box
        activity.findViewById<View>(R.id.nav_search).performClick()
        ShadowLooper.idleMainLooper()
        val searchView = activity.supportFragmentManager.findFragmentByTag("SEARCH")!!.requireView()
        searchView.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(themed.resources.displayMetrics.heightPixels, View.MeasureSpec.AT_MOST)
        )
        searchView.layout(0, 0, searchView.measuredWidth, searchView.measuredHeight)
        assertEquals(View.VISIBLE, searchView.findViewById<View>(R.id.search_empty_card).visibility)
        assertTrue(searchView.findViewById<View>(R.id.search_edit_text).width > 0)

        // Control Center 45m / 60m sleep timer chips within 360dp
        activity.openControlCenter()
        ShadowLooper.idleMainLooper()
        val ccSheet = activity.supportFragmentManager
            .findFragmentByTag(AuroraControlCenterSheet.TAG) as AuroraControlCenterSheet
        val ccView = ccSheet.requireView()
        ccView.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(themed.resources.displayMetrics.heightPixels, View.MeasureSpec.AT_MOST)
        )
        ccView.layout(0, 0, ccView.measuredWidth, ccView.measuredHeight)
        val chip45 = ccView.findViewById<View>(R.id.cc_sleep_45)
        val chip60 = ccView.findViewById<View>(R.id.cc_sleep_60)
        assertNotNull(chip45)
        assertNotNull(chip60)
        assertTrue(chip45.width > 0)
        assertTrue(chip60.width > 0)
        ccSheet.dismissAllowingStateLoss()
        ShadowLooper.idleMainLooper()

        // Now Playing Quick Audio sheet horizontal volume bar & seekbar width > 0
        activity.openNowPlayingScreen()
        ShadowLooper.idleMainLooper()
        val npView = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!.requireView()
        npView.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(themed.resources.displayMetrics.heightPixels, View.MeasureSpec.EXACTLY)
        )
        npView.layout(0, 0, widthPx, themed.resources.displayMetrics.heightPixels)
        assertTrue(npView.findViewById<View>(R.id.np_seekbar).width > 0)
        npView.findViewById<View>(R.id.btn_np_audio).performClick()
        ShadowLooper.idleMainLooper()
        val audioSheetDialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()!!
        val audioSheetView = audioSheetDialog.findViewById<View>(R.id.np_audio_sheet_root)
        audioSheetView.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(themed.resources.displayMetrics.heightPixels, View.MeasureSpec.AT_MOST)
        )
        audioSheetView.layout(0, 0, audioSheetView.measuredWidth, audioSheetView.measuredHeight)
        assertTrue(audioSheetView.findViewById<View>(R.id.np_sheet_volume_seekbar).width > 0)
        assertNotNull(audioSheetView.findViewById<View>(R.id.np_sheet_volume_icon))
        assertEquals("100%", audioSheetView.findViewById<TextView>(R.id.np_sheet_volume_value).text.toString())
        audioSheetDialog.dismiss()
        ShadowLooper.idleMainLooper()

        // Settings Category shortened title fits within 360dp
        activity.openSettingsCategoryScreen(SettingsCategoryFragment.CAT_PLAYBACK)
        ShadowLooper.idleMainLooper()
        val catView = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!.requireView()
        catView.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(themed.resources.displayMetrics.heightPixels, View.MeasureSpec.AT_MOST)
        )
        catView.layout(0, 0, catView.measuredWidth, catView.measuredHeight)
        val catTitle = catView.findViewById<TextView>(R.id.category_title)
        assertEquals("Reproducción y apagado", catTitle.text.toString())
        assertTrue(catTitle.right <= widthPx)

        controller.pause().stop().destroy()
    }

    @Test
    fun `ripple glass drawables, duplicate screen guard, atomic playlist order, and time toggle work`() {
        val themed = ContextThemeWrapper(app, R.style.Theme_AuroraMusic)
        assertTrue(ContextCompat.getDrawable(themed, R.drawable.bg_liquid_glass_card) is RippleDrawable)
        assertTrue(ContextCompat.getDrawable(themed, R.drawable.bg_glass_balanced) is RippleDrawable)
        assertTrue(ContextCompat.getDrawable(themed, R.drawable.bg_nav_tab_idle) is RippleDrawable)

        // Atomic playlist reorder preserves every track
        runBlocking {
            val playlistId = app.musicRepository.createPlaylist("Mix Atomic")
            try {
                app.musicRepository.addTrackToPlaylist(playlistId, "content://audio/a")
                app.musicRepository.addTrackToPlaylist(playlistId, "content://audio/b")
                app.musicRepository.addTrackToPlaylist(playlistId, "content://audio/c")
                app.musicRepository.reorderPlaylistTrack(playlistId, 0, 2)
                val reordered = com.example.data.local.AuroraDatabase.getInstance(app)
                    .auroraDao()
                    .observeAllPlaylistRefs()
                    .first()
                    .filter { it.playlistId == playlistId }
                    .sortedBy { it.sortOrder }
                assertEquals(
                    listOf("content://audio/b", "content://audio/c", "content://audio/a"),
                    reordered.map { it.trackUri }
                )
            } finally {
                app.musicRepository.deletePlaylist(playlistId)
            }
        }

        // Duplicate secondary screen open guard + NowPlaying remaining/total toggle
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        activity.openSettingsScreen()
        activity.openSettingsScreen()
        ShadowLooper.idleMainLooper()
        assertEquals(1, activity.supportFragmentManager.backStackEntryCount)

        activity.openNowPlayingScreen()
        activity.openNowPlayingScreen()
        ShadowLooper.idleMainLooper()
        assertEquals(2, activity.supportFragmentManager.backStackEntryCount)

        val npView = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!.requireView()
        val timeEnd = npView.findViewById<TextView>(R.id.np_time_remaining)
        assertTrue(timeEnd.text.toString().startsWith("-"))
        timeEnd.performClick()
        assertFalse(timeEnd.text.toString().startsWith("-"))
        timeEnd.performClick()
        assertTrue(timeEnd.text.toString().startsWith("-"))

        controller.pause().stop().destroy()
    }

    @Test
    @Config(qualifiers = "w360dp-h760dp-xhdpi")
    fun `etapa 1 5-tab navigation, coordinator, Room v2 video persistence, and splash work at 360dp`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        val widthPx = activity.resources.displayMetrics.widthPixels
        val navBar = activity.findViewById<View>(R.id.glass_nav_bar)
        navBar.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        navBar.layout(0, 0, navBar.measuredWidth, navBar.measuredHeight)

        listOf(R.id.nav_home, R.id.nav_library, R.id.nav_videos, R.id.nav_playlists, R.id.nav_search)
            .forEach { tabId ->
                val tab = activity.findViewById<View>(tabId)
                assertNotNull(tab)
                assertTrue("Tab $tabId width must be > 0", tab.width > 0)
                assertTrue("Tab $tabId must fit within 360dp", tab.right <= widthPx)
            }

        // Open Videos tab cleanly
        activity.findViewById<View>(R.id.nav_videos).performClick()
        ShadowLooper.idleMainLooper()
        val videosFrag = activity.supportFragmentManager.findFragmentByTag("VIDEOS")
        assertNotNull(videosFrag)
        assertTrue(videosFrag is com.example.ui.video.VideosFragment)

        // Splash overlay exists and can dismiss cleanly without leaks
        val splash = activity.findViewById<View>(R.id.splash_overlay)
        assertNotNull(splash)
        val splashCtrl = com.example.ui.splash.AuroraSplashController()
        splashCtrl.start(
            overlay = splash,
            logoCard = activity.findViewById(R.id.splash_logo_card),
            outerHalo = activity.findViewById(R.id.splash_halo_outer),
            innerHalo = activity.findViewById(R.id.splash_halo_inner),
            titleView = activity.findViewById(R.id.splash_title),
            subtitleView = activity.findViewById(R.id.splash_subtitle),
            bars = listOf(
                activity.findViewById(R.id.splash_bar_1),
                activity.findViewById(R.id.splash_bar_2),
                activity.findViewById(R.id.splash_bar_3)
            ),
            mode = AuroraEngineMode.GAMING_EXTREME,
            onComplete = { }
        )
        assertEquals(View.GONE, splash.visibility)

        // Coordinator never leaves music and video active simultaneously
        app.mediaCoordinator.onMusicPlaybackStarting()
        assertEquals(com.example.domain.model.ActiveMediaType.MUSIC, app.mediaCoordinator.activeMediaType.value)
        app.mediaCoordinator.onVideoPlaybackStarting(
            com.example.domain.model.ActiveVideoSummary(
                contentUri = "content://media/external/video/media/9",
                title = "Demo Clip",
                durationMs = 60_000L,
                positionMs = 0L,
                isPlaying = true
            )
        )
        assertEquals(com.example.domain.model.ActiveMediaType.VIDEO, app.mediaCoordinator.activeMediaType.value)
        app.mediaCoordinator.onVideoPlaybackReleased()
        assertEquals(com.example.domain.model.ActiveMediaType.NONE, app.mediaCoordinator.activeMediaType.value)

        // Room v2 video history & collections persistence
        runBlocking {
            val colId = app.videoRepository.createVideoCollection("Favoritos HD")
            try {
                val uri = "content://media/external/video/media/777"
                app.videoRepository.saveVideoProgress(uri, "Clip HD", 15_000L, 90_000L, false)
                app.videoRepository.toggleFavoriteVideo(uri, "Clip HD")
                app.videoRepository.addVideoToCollection(colId, uri)

                val hist = app.videoRepository.getHistoryForVideo(uri)
                assertNotNull(hist)
                assertEquals(15_000L, hist!!.positionMs)
                assertTrue(hist.isFavorite)
                app.videoRepository.removeDeletedVideo(uri)
            } finally {
                app.videoRepository.deleteVideoCollection(colId)
            }
        }

        controller.pause().stop().destroy()
    }

    @Test
    @Config(qualifiers = "w360dp-h760dp-xhdpi")
    fun `etapa 2 video library grid list adapters filters sort metadata and layout bounds work at 360dp`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val vm = ViewModelProvider(activity)[MainViewModel::class.java]
        ShadowLooper.idleMainLooper()

        val sampleVideos = listOf(
            com.example.domain.model.VideoItem(
                id = 1L,
                contentUri = "content://media/external/video/media/1",
                title = "Beta Sunset",
                displayName = "beta_sunset.mp4",
                durationMs = 120_000L,
                sizeBytes = 25_000_000L,
                width = 1920,
                height = 1080,
                mimeType = "video/mp4",
                folderPath = "/Movies/Trips",
                folderName = "Trips",
                dateAddedSec = 200L,
                isSafSource = false,
                lastPositionMs = 45_000L,
                isFavorite = true,
                isCompleted = false,
                lastPlayedAtMs = 9_000L
            ),
            com.example.domain.model.VideoItem(
                id = 2L,
                contentUri = "content://com.android.externalstorage.documents/tree/primary%3AVideos/document/2",
                title = "Alpha Clip",
                displayName = "alpha.mkv",
                durationMs = 300_000L,
                sizeBytes = 80_000_000L,
                width = 0,
                height = 0,
                mimeType = "video/x-matroska",
                folderPath = "saf://videos",
                folderName = "SAF Vídeos",
                dateAddedSec = 500L,
                isSafSource = true,
                lastPositionMs = 0L,
                isFavorite = false,
                isCompleted = false,
                lastPlayedAtMs = 0L
            )
        )

        // Transform checks: sort + filter + query
        assertEquals(
            listOf("Alpha Clip", "Beta Sunset"),
            vm.applyVideoTransform(
                sampleVideos,
                com.example.domain.model.VideoFilterTab.ALL,
                com.example.domain.model.VideoSortOrder.NAME_ASC,
                ""
            ).map { it.title }
        )
        assertEquals(
            listOf("Alpha Clip", "Beta Sunset"),
            vm.applyVideoTransform(
                sampleVideos,
                com.example.domain.model.VideoFilterTab.ALL,
                com.example.domain.model.VideoSortOrder.DURATION_DESC,
                ""
            ).map { it.title }
        )
        assertEquals(
            listOf("Beta Sunset"),
            vm.applyVideoTransform(
                sampleVideos,
                com.example.domain.model.VideoFilterTab.FAVORITES,
                com.example.domain.model.VideoSortOrder.RECENT,
                ""
            ).map { it.title }
        )
        assertEquals(
            listOf("Beta Sunset"),
            vm.applyVideoTransform(
                sampleVideos,
                com.example.domain.model.VideoFilterTab.CONTINUE,
                com.example.domain.model.VideoSortOrder.RECENT,
                ""
            ).map { it.title }
        )
        assertEquals(
            listOf("Alpha Clip"),
            vm.applyVideoTransform(
                sampleVideos,
                com.example.domain.model.VideoFilterTab.ALL,
                com.example.domain.model.VideoSortOrder.RECENT,
                "saf"
            ).map { it.title }
        )

        // Metadata safety: no fabricated resolution when width/height are 0
        val metaNoRes = com.example.ui.video.VideoArtworkBinder.formatCompactMeta(sampleVideos[1])
        assertFalse(metaNoRes.contains("0x0"))
        assertTrue(metaNoRes.contains("SAF"))
        val metaFull = com.example.ui.video.VideoArtworkBinder.formatCompactMeta(sampleVideos[0])
        assertTrue(metaFull.contains("1920x1080"))

        // Adapter Grid & List binding checks
        val themed = ContextThemeWrapper(app, R.style.Theme_AuroraMusic)
        val cache = ArtworkCache(app)
        val videoAdapter = com.example.ui.adapter.VideoAdapter(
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
        videoAdapter.submitList(sampleVideos)
        val rv = RecyclerView(themed).apply { layoutManager = GridLayoutManager(themed, 2) }

        val gridHolder = videoAdapter.onCreateViewHolder(rv, com.example.ui.adapter.VideoAdapter.VIEW_TYPE_GRID)
        videoAdapter.onBindViewHolder(gridHolder, 0)
        assertEquals(View.VISIBLE, gridHolder.itemView.findViewById<View>(R.id.video_favorite_badge).visibility)
        assertEquals(View.VISIBLE, gridHolder.itemView.findViewById<View>(R.id.video_resume_progress).visibility)
        assertEquals("2:00", gridHolder.itemView.findViewById<TextView>(R.id.video_duration_badge).text.toString())

        videoAdapter.isGridMode = false
        val listHolder = videoAdapter.onCreateViewHolder(rv, com.example.ui.adapter.VideoAdapter.VIEW_TYPE_LIST)
        videoAdapter.onBindViewHolder(listHolder, 1)
        assertEquals(View.GONE, listHolder.itemView.findViewById<View>(R.id.video_favorite_badge).visibility)
        assertEquals(View.GONE, listHolder.itemView.findViewById<View>(R.id.video_resume_progress).visibility)
        assertEquals("5:00", listHolder.itemView.findViewById<TextView>(R.id.video_duration_badge).text.toString())

        // Folder adapter SAF button visibility check
        val folderAdapter = com.example.ui.adapter.VideoFolderAdapter(
            onFolderClick = {},
            onRemoveSafFolder = {}
        )
        folderAdapter.submitList(
            listOf(
                com.example.domain.model.VideoFolderGroup("Trips", "/Movies/Trips", false, null, listOf(sampleVideos[0])),
                com.example.domain.model.VideoFolderGroup("SAF Vídeos", "saf://videos", true, "saf://videos", listOf(sampleVideos[1]))
            )
        )
        val f0 = folderAdapter.onCreateViewHolder(rv, 0)
        folderAdapter.onBindViewHolder(f0, 0)
        assertEquals(View.GONE, f0.itemView.findViewById<View>(R.id.btn_video_folder_remove_saf).visibility)
        val f1 = folderAdapter.onCreateViewHolder(rv, 0)
        folderAdapter.onBindViewHolder(f1, 1)
        assertEquals(View.VISIBLE, f1.itemView.findViewById<View>(R.id.btn_video_folder_remove_saf).visibility)

        // VideosFragment UI + 360dp bounds + Grid/List toggle + 5 filter tabs
        activity.findViewById<View>(R.id.nav_videos).performClick()
        ShadowLooper.idleMainLooper()
        val videosFrag = activity.supportFragmentManager.findFragmentByTag("VIDEOS") as com.example.ui.video.VideosFragment
        val vRoot = videosFrag.requireView()
        val widthPx = activity.resources.displayMetrics.widthPixels
        val heightPx = activity.resources.displayMetrics.heightPixels

        vRoot.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.AT_MOST)
        )
        vRoot.layout(0, 0, vRoot.measuredWidth, vRoot.measuredHeight)

        listOf(
            R.id.videos_title,
            R.id.videos_count_subtitle,
            R.id.btn_videos_search,
            R.id.btn_videos_sort,
            R.id.btn_videos_view_mode,
            R.id.btn_videos_more
        ).forEach { id ->
            val child = vRoot.findViewById<View>(id)
            assertNotNull(child)
            assertTrue(child.right <= widthPx)
        }

        val rvVideos = vRoot.findViewById<RecyclerView>(R.id.rv_videos)
        assertTrue(rvVideos.layoutManager is GridLayoutManager)

        vRoot.findViewById<View>(R.id.btn_videos_view_mode).performClick()
        ShadowLooper.idleMainLooper()
        assertFalse(vm.videoGridMode.value)
        assertTrue(rvVideos.layoutManager is LinearLayoutManager)
        assertFalse(rvVideos.layoutManager is GridLayoutManager)

        vRoot.findViewById<View>(R.id.btn_videos_search).performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(View.VISIBLE, vRoot.findViewById<View>(R.id.videos_search_card).visibility)

        listOf(
            R.id.tab_video_folders,
            R.id.tab_video_recent,
            R.id.tab_video_favorites,
            R.id.tab_video_continue,
            R.id.tab_video_all
        ).forEach { tabId ->
            vRoot.findViewById<View>(tabId).performClick()
            ShadowLooper.idleMainLooper()
        }
        assertEquals(com.example.domain.model.VideoFilterTab.ALL, vm.videoFilterTab.value)
        assertEquals(View.VISIBLE, vRoot.findViewById<View>(R.id.videos_empty_card).visibility)

        // Thumbnail cache graceful miss & eviction check
        runBlocking {
            val miss = cache.loadVideoThumbnail("content://invalid/video/999")
            assertEquals(null, miss)
            cache.evictVideoThumbnail("content://invalid/video/999")
        }

        controller.pause().stop().destroy()
    }

    @Test
    @Config(qualifiers = "w360dp-h760dp-xhdpi")
    fun `etapa 3 video player activity hud bounds lock aspect coordinator and clean release work`() {
        val sampleVideo = com.example.domain.model.VideoItem(
            id = 55L,
            contentUri = "content://media/external/video/media/55",
            title = "Aurora Test Cinema 1080p",
            displayName = "aurora_cinema.mp4",
            durationMs = 180_000L,
            sizeBytes = 42_000_000L,
            width = 1920,
            height = 1080,
            mimeType = "video/mp4",
            folderPath = "/Movies",
            folderName = "Movies",
            dateAddedSec = 1000L,
            isSafSource = false,
            lastPositionMs = 20_000L,
            isFavorite = false
        )

        // Ensure launching VideoPlayerActivity via MainActivity dispatches the right Intent
        val mainController = Robolectric.buildActivity(MainActivity::class.java).setup()
        val mainActivity = mainController.get()
        ShadowLooper.idleMainLooper()
        mainActivity.openVideoPlayer(sampleVideo, startFromBeginning = false, queue = listOf(sampleVideo))
        var launchedIntent: android.content.Intent? = null
        val deadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < deadline && launchedIntent == null) {
            ShadowLooper.idleMainLooper()
            launchedIntent = Shadows.shadowOf(mainActivity).nextStartedActivity
            if (launchedIntent == null) Thread.sleep(15L)
        }
        assertNotNull(launchedIntent)
        assertEquals(
            com.example.ui.video.VideoPlayerActivity::class.java.name,
            launchedIntent!!.component?.className
        )
        mainController.pause().stop().destroy()

        // Launch VideoPlayerActivity directly
        val sessionId = app.videoRepository.registerPlaybackQueue(listOf(sampleVideo.contentUri))
        val vpIntent = com.example.ui.video.VideoPlayerActivity.createIntent(
            context = app,
            video = sampleVideo,
            startFromBeginning = false,
            queueSessionId = sessionId
        )
        val vpController = Robolectric.buildActivity(
            com.example.ui.video.VideoPlayerActivity::class.java,
            vpIntent
        ).setup()
        val vpActivity = vpController.get()
        ShadowLooper.idleMainLooper()

        // Verify coordinator switched to VIDEO without playing music
        assertEquals(
            com.example.domain.model.ActiveMediaType.VIDEO,
            app.mediaCoordinator.activeMediaType.value
        )

        val root = vpActivity.findViewById<View>(R.id.vp_root)
        val widthPx = vpActivity.resources.displayMetrics.widthPixels
        val heightPx = vpActivity.resources.displayMetrics.heightPixels
        root.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, widthPx, heightPx)

        listOf(
            R.id.btn_vp_back,
            R.id.vp_title,
            R.id.btn_vp_favorite,
            R.id.btn_vp_more,
            R.id.vp_seekbar,
            R.id.btn_vp_prev,
            R.id.btn_vp_rewind,
            R.id.btn_vp_play_pause,
            R.id.btn_vp_forward,
            R.id.btn_vp_next
        ).forEach { id ->
            val v = vpActivity.findViewById<View>(id)
            assertNotNull(v)
            assertTrue("View $id right=${v.right} > width=$widthPx", v.right <= widthPx)
        }

        assertEquals("Aurora Test Cinema 1080p", vpActivity.findViewById<TextView>(R.id.vp_title).text.toString())

        // Aspect ratio cycle check
        val aspectChip = vpActivity.findViewById<GlassChip>(R.id.chip_vp_aspect)
        val playerView = vpActivity.findViewById<androidx.media3.ui.PlayerView>(R.id.vp_player_view)
        aspectChip.performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM, playerView.resizeMode)
        aspectChip.performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL, playerView.resizeMode)

        // Touch Lock & Unlock flow
        val hud = vpActivity.findViewById<View>(R.id.vp_hud_container)
        val unlockBtn = vpActivity.findViewById<View>(R.id.btn_vp_unlock_overlay)
        vpActivity.findViewById<View>(R.id.chip_vp_lock).performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(View.GONE, hud.visibility)
        assertEquals(View.VISIBLE, unlockBtn.visibility)

        unlockBtn.performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(View.VISIBLE, hud.visibility)
        assertEquals(View.GONE, unlockBtn.visibility)

        // Release on destroy clears player & notifies coordinator (never auto-resumes music)
        vpController.pause().stop().destroy()
        ShadowLooper.idleMainLooper()
        assertEquals(null, playerView.player)
        assertEquals(
            com.example.domain.model.ActiveMediaType.NONE,
            app.mediaCoordinator.activeMediaType.value
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h760dp-xhdpi")
    fun `etapa 4 dual collections music video separation reorder detail and history cleanup work`() {
        runBlocking {
            val colId = app.videoRepository.createVideoCollection("Documentales")
            app.videoRepository.addVideosToCollection(
                colId,
                listOf("content://vid/a", "content://vid/b", "content://vid/c")
            )

            // Reorder video collection item index 0 -> 2 and verify persisted order
            app.videoRepository.reorderVideoCollectionItem(colId, 0, 2)
            val reorderedRefs = com.example.data.local.AuroraDatabase.getInstance(app)
                .auroraDao()
                .observeAllVideoCollectionItems()
                .first()
                .filter { it.collectionId == colId }
                .sortedBy { it.sortOrder }
                .map { it.videoUri }
            assertEquals(listOf("content://vid/b", "content://vid/c", "content://vid/a"), reorderedRefs)

            // Save progress + favorite, then verify clearVideoHistory clears resume while preserving favorite
            app.videoRepository.toggleFavoriteVideo("content://vid/a", "Clip A")
            app.videoRepository.saveVideoProgress("content://vid/a", "Clip A", 45_000L, 120_000L, false)
            app.videoRepository.clearVideoHistory()
            val entry = app.videoRepository.getHistoryForVideo("content://vid/a")
            assertNotNull(entry)
            assertEquals(0L, entry!!.positionMs)
            assertEquals(0L, entry.lastPlayedAtMs)
            assertTrue(entry.isFavorite)
            app.videoRepository.deleteVideoCollection(colId)
        }

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        // Navigate directly to Video tab of Colecciones via navigator
        activity.openCollectionsVideosTab()
        ShadowLooper.idleMainLooper()

        val collectionsFrag = activity.supportFragmentManager.findFragmentByTag("PLAYLISTS") as PlaylistsFragment
        val root = collectionsFrag.requireView()
        val widthPx = activity.resources.displayMetrics.widthPixels
        val heightPx = activity.resources.displayMetrics.heightPixels

        root.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.AT_MOST)
        )
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)

        listOf(
            R.id.collections_title,
            R.id.playlists_subtitle,
            R.id.tab_collections_music,
            R.id.tab_collections_video,
            R.id.btn_create_playlist
        ).forEach { id ->
            val v = root.findViewById<View>(id)
            assertNotNull(v)
            assertTrue("View $id right=${v.right} > width=$widthPx", v.right <= widthPx)
        }

        val rv = root.findViewById<RecyclerView>(R.id.rv_playlists)
        assertTrue(rv.adapter is com.example.ui.adapter.VideoCollectionAdapter)
        assertTrue(root.findViewById<View>(R.id.tab_collections_video).isSelected)
        assertFalse(root.findViewById<View>(R.id.tab_collections_music).isSelected)

        // Switch to Music tab inside Colecciones and confirm PlaylistAdapter is active
        root.findViewById<View>(R.id.tab_collections_music).performClick()
        ShadowLooper.idleMainLooper()
        assertTrue(rv.adapter is com.example.ui.adapter.PlaylistAdapter)
        assertTrue(root.findViewById<View>(R.id.tab_collections_music).isSelected)

        // Open VideoCollectionDetailFragment via navigator and validate 360dp bounds
        val testColId = runBlocking { app.videoRepository.createVideoCollection("Viajes HD") }
        ShadowLooper.idleMainLooper()
        activity.openVideoCollectionDetailScreen(testColId)
        ShadowLooper.idleMainLooper()

        val detailFrag = activity.supportFragmentManager.findFragmentByTag("VIDEO_COLLECTION_DETAIL")
            as com.example.ui.video.VideoCollectionDetailFragment
        val dRoot = detailFrag.requireView()
        dRoot.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.AT_MOST)
        )
        dRoot.layout(0, 0, dRoot.measuredWidth, dRoot.measuredHeight)

        listOf(
            R.id.btn_vcol_detail_back,
            R.id.detail_vcol_name,
            R.id.btn_vcol_detail_more,
            R.id.btn_vcol_detail_play,
            R.id.btn_vcol_detail_shuffle,
            R.id.btn_vcol_detail_add
        ).forEach { id ->
            val v = dRoot.findViewById<View>(id)
            assertNotNull(v)
            assertTrue("Detail view $id right=${v.right} > width=$widthPx", v.right <= widthPx)
        }

        runBlocking { app.videoRepository.deleteVideoCollection(testColId) }
        controller.pause().stop().destroy()
    }

    @Test
    @Config(qualifiers = "w360dp-h760dp-xhdpi")
    fun `etapa 5 dual home search control center and separated music video general settings work within 360dp`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        val widthPx = activity.resources.displayMetrics.widthPixels
        val heightPx = activity.resources.displayMetrics.heightPixels

        fun assertInside360dp(root: View, vararg viewIds: Int) {
            root.measure(
                View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.AT_MOST)
            )
            root.layout(0, 0, root.measuredWidth, root.measuredHeight)
            viewIds.forEach { id ->
                val child = root.findViewById<View>(id)
                val name = root.resources.getResourceEntryName(id)
                assertNotNull("Expected view $name", child)
                if (child.isShown) {
                    val loc = IntArray(2)
                    val rootLoc = IntArray(2)
                    child.getLocationOnScreen(loc)
                    root.getLocationOnScreen(rootLoc)
                    val relLeft = loc[0] - rootLoc[0]
                    val relRight = relLeft + child.width
                    assertTrue("View $name width=${child.width} must be > 0", child.width > 0)
                    assertTrue("View $name left=$relLeft < 0", relLeft >= 0)
                    assertTrue("View $name right=$relRight > screen=$widthPx", relRight <= widthPx)
                }
            }
        }

        // 1. Dual Home cards (Music + Video) & HomeVideoCardAdapter binding
        val homeView = activity.supportFragmentManager.findFragmentByTag("HOME")!!.requireView()
        assertInside360dp(
            homeView,
            R.id.btn_home_open_music,
            R.id.home_music_count,
            R.id.btn_home_open_videos,
            R.id.home_videos_count
        )
        homeView.findViewById<View>(R.id.btn_home_open_videos).performClick()
        ShadowLooper.idleMainLooper()
        assertNotNull(activity.supportFragmentManager.findFragmentByTag("VIDEOS"))

        val themed = ContextThemeWrapper(app, R.style.Theme_AuroraMusic)
        val homeVidCardAdapter = com.example.ui.adapter.HomeVideoCardAdapter(ArtworkCache(app)) { _, _ -> }
        val demoVideo = com.example.domain.model.VideoItem(
            id = 77L,
            contentUri = "content://media/external/video/media/77",
            title = "Aurora Live Concert 4K",
            displayName = "Aurora_Live_4K.mp4",
            durationMs = 240_000L,
            sizeBytes = 64_000_000L,
            width = 1920,
            height = 1080,
            lastPositionMs = 60_000L,
            lastPlayedAtMs = 1_700_000_000_000L
        )
        homeVidCardAdapter.submitList(listOf(demoVideo))
        val rvCards = RecyclerView(themed).apply { layoutManager = LinearLayoutManager(themed, RecyclerView.HORIZONTAL, false) }
        val cardHolder = homeVidCardAdapter.onCreateViewHolder(rvCards, 0)
        homeVidCardAdapter.onBindViewHolder(cardHolder, 0)
        cardHolder.itemView.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        cardHolder.itemView.layout(0, 0, cardHolder.itemView.measuredWidth, cardHolder.itemView.measuredHeight)
        assertTrue(cardHolder.itemView.measuredWidth in 1..widthPx)

        // 2. Dual Global Search (Music + Video + Video Collections)
        activity.openSearchScreen()
        ShadowLooper.idleMainLooper()
        val searchFrag = activity.supportFragmentManager.findFragmentByTag("SEARCH") as SearchFragment
        val searchRoot = searchFrag.requireView()
        assertInside360dp(
            searchRoot,
            R.id.search_glass_card,
            R.id.search_edit_text,
            R.id.chip_search_all,
            R.id.chip_search_tracks
        )
        assertNotNull(searchRoot.findViewById<View>(R.id.chip_search_videos))
        assertNotNull(searchRoot.findViewById<View>(R.id.chip_search_albums))
        assertNotNull(searchRoot.findViewById<View>(R.id.chip_search_artists))
        assertNotNull(searchRoot.findViewById<View>(R.id.chip_search_playlists))
        val createdColId = runBlocking { app.videoRepository.createVideoCollection("Conciertos 4K") }
        ShadowLooper.idleMainLooper()
        val vm = ViewModelProvider(activity)[MainViewModel::class.java]
        vm.updateSearchQuery("Conciertos")
        ShadowLooper.idleMainLooper()
        searchRoot.findViewById<View>(R.id.chip_search_videos).performClick()
        ShadowLooper.idleMainLooper()
        assertTrue(searchRoot.findViewById<View>(R.id.chip_search_videos).isSelected)
        runBlocking { app.videoRepository.deleteVideoCollection(createdColId) }

        // 3. Control Center with Active Video context row & Videos shortcut
        app.mediaCoordinator.onVideoPlaybackStarting(
            com.example.domain.model.ActiveVideoSummary(
                contentUri = demoVideo.contentUri,
                title = "Trailer Demo 4K",
                durationMs = 180_000L,
                positionMs = 42_000L,
                isPlaying = true
            )
        )
        ShadowLooper.idleMainLooper()
        activity.openControlCenter()
        ShadowLooper.idleMainLooper()
        val ccSheet = activity.supportFragmentManager
            .findFragmentByTag(AuroraControlCenterSheet.TAG) as AuroraControlCenterSheet
        val ccRoot = ccSheet.requireView()
        assertEquals(View.VISIBLE, ccRoot.findViewById<View>(R.id.cc_video_quick_row).visibility)
        assertEquals(
            "Trailer Demo 4K",
            ccRoot.findViewById<TextView>(R.id.cc_video_quick_title).text.toString()
        )
        assertInside360dp(
            ccRoot,
            R.id.cc_video_quick_row,
            R.id.cc_chip_eq,
            R.id.cc_btn_personalize,
            R.id.cc_btn_settings
        )
        ccSheet.dismissAllowingStateLoss()
        app.mediaCoordinator.onVideoPlaybackReleased()
        ShadowLooper.idleMainLooper()

        // 4. Settings separated into Música · Vídeo · General + Video category cards
        activity.openSettingsScreen()
        ShadowLooper.idleMainLooper()
        val settingsFrag = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as SettingsFragment
        val sRoot = settingsFrag.requireView()
        assertInside360dp(
            sRoot,
            R.id.chip_settings_sec_all,
            R.id.chip_settings_sec_music,
            R.id.chip_settings_sec_video,
            R.id.chip_settings_sec_general,
            R.id.settings_group_video,
            R.id.settings_cat_video_player,
            R.id.settings_cat_video_library
        )

        sRoot.findViewById<View>(R.id.chip_settings_sec_music).performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(View.VISIBLE, sRoot.findViewById<View>(R.id.settings_group_audio).visibility)
        assertEquals(View.GONE, sRoot.findViewById<View>(R.id.settings_group_video).visibility)
        assertEquals(View.GONE, sRoot.findViewById<View>(R.id.settings_group_interface).visibility)

        sRoot.findViewById<View>(R.id.chip_settings_sec_video).performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(View.VISIBLE, sRoot.findViewById<View>(R.id.settings_group_video).visibility)
        assertEquals(View.GONE, sRoot.findViewById<View>(R.id.settings_group_audio).visibility)

        sRoot.findViewById<View>(R.id.chip_settings_sec_general).performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(View.VISIBLE, sRoot.findViewById<View>(R.id.settings_group_interface).visibility)
        assertEquals(View.VISIBLE, sRoot.findViewById<View>(R.id.settings_group_performance).visibility)
        assertEquals(View.VISIBLE, sRoot.findViewById<View>(R.id.settings_group_system).visibility)
        assertEquals(View.GONE, sRoot.findViewById<View>(R.id.settings_group_video).visibility)

        sRoot.findViewById<View>(R.id.chip_settings_sec_all).performClick()
        ShadowLooper.idleMainLooper()

        // Open Video Player category and verify preferences persistence
        sRoot.findViewById<View>(R.id.settings_cat_video_player).performClick()
        ShadowLooper.idleMainLooper()
        val vpCat = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as SettingsCategoryFragment
        val vpRoot = vpCat.requireView()
        assertInside360dp(
            vpRoot,
            R.id.settings_card_video_player,
            R.id.chip_vid_speed_125,
            R.id.chip_vid_seek_15,
            R.id.chip_vid_orient_land,
            R.id.switch_vid_pip
        )
        vpRoot.findViewById<View>(R.id.chip_vid_speed_125).performClick()
        vpRoot.findViewById<View>(R.id.chip_vid_seek_15).performClick()
        vpRoot.findViewById<View>(R.id.chip_vid_orient_land).performClick()
        vpRoot.findViewById<android.widget.CompoundButton>(R.id.switch_vid_pip).isChecked = false
        ShadowLooper.idleMainLooper()

        runBlocking {
            val snap = app.preferences.getSnapshot()
            assertEquals(1.25f, snap.videoDefaultSpeed, 0.01f)
            assertEquals(15, snap.videoSeekSeconds)
            assertEquals(com.example.domain.model.VideoOrientationMode.LANDSCAPE, snap.videoOrientationMode)
            assertFalse(snap.videoPipEnabled)
            // Restore defaults
            app.preferences.setVideoDefaultSpeed(1.0f)
            app.preferences.setVideoSeekSeconds(10)
            app.preferences.setVideoOrientationMode(com.example.domain.model.VideoOrientationMode.AUTO)
            app.preferences.setVideoPipEnabled(true)
        }

        // Back -> open Video Library category and validate bounds
        activity.navigateBack()
        ShadowLooper.idleMainLooper()
        sRoot.findViewById<View>(R.id.settings_cat_video_library).performClick()
        ShadowLooper.idleMainLooper()
        val vlCat = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as SettingsCategoryFragment
        assertInside360dp(
            vlCat.requireView(),
            R.id.settings_card_video_library,
            R.id.btn_settings_rescan_videos,
            R.id.btn_settings_add_video_saf,
            R.id.btn_settings_clear_video_history
        )

        controller.pause().stop().destroy()
    }

    @Test
    fun `etapa 6 coordinator, mini-player video-tab hiding, trim memory, and branding placeholders work`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        // Now Playing empty state binds cleanly without stale brand strings
        activity.openNowPlayingScreen()
        ShadowLooper.idleMainLooper()
        val npView = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!.requireView()
        assertEquals(
            "Selecciona música de tu biblioteca",
            npView.findViewById<TextView>(R.id.np_artist_album).text.toString()
        )
        activity.navigateBack()
        ShadowLooper.idleMainLooper()

        // Mini-player remains hidden on Videos tab when paused
        activity.findViewById<View>(R.id.nav_videos).performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(View.GONE, activity.findViewById<View>(R.id.mini_player_card).visibility)

        // Switching from video summary to music clears stale activeVideoSummary
        app.mediaCoordinator.onVideoPlaybackStarting(
            com.example.domain.model.ActiveVideoSummary(
                contentUri = "content://media/external/video/media/88",
                title = "Live Set",
                durationMs = 90_000L,
                positionMs = 10_000L,
                isPlaying = true
            )
        )
        assertNotNull(app.mediaCoordinator.activeVideoSummary.value)
        app.mediaCoordinator.onMusicPlaybackStarting()
        assertEquals(com.example.domain.model.ActiveMediaType.MUSIC, app.mediaCoordinator.activeMediaType.value)
        assertEquals(null, app.mediaCoordinator.activeVideoSummary.value)

        // Memory trim hooks execute cleanly without throwing
        app.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        app.onLowMemory()
        assertEquals(0, app.artworkCache.cachedCount())

        controller.pause().stop().destroy()
    }

    @Test
    @Config(qualifiers = "w360dp-h760dp-xhdpi")
    fun `etapa 7 personalization hub, cosmic splash, icon rebrand, and enhanced audio playback work cleanly at 360dp`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        val widthPx = activity.resources.displayMetrics.widthPixels
        val heightPx = activity.resources.displayMetrics.heightPixels

        fun assertInsideScreen360(root: View, vararg viewIds: Int) {
            root.measure(
                View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.AT_MOST)
            )
            root.layout(0, 0, root.measuredWidth, root.measuredHeight)
            viewIds.forEach { id ->
                val child = root.findViewById<View>(id)
                val name = root.resources.getResourceEntryName(id)
                assertNotNull("Missing view $name", child)
                if (child.isShown) {
                    val loc = IntArray(2)
                    val rootLoc = IntArray(2)
                    child.getLocationOnScreen(loc)
                    root.getLocationOnScreen(rootLoc)
                    val relLeft = loc[0] - rootLoc[0]
                    val relRight = relLeft + child.width
                    assertTrue("View $name width=${child.width} must be > 0", child.width > 0)
                    assertTrue("View $name left=$relLeft < 0", relLeft >= 0)
                    assertTrue("View $name right=$relRight > screen=$widthPx", relRight <= widthPx)
                }
            }
        }

        // 1. Rebrand & custom icon drawable checks
        assertEquals("AURORA", activity.getString(R.string.app_name))
        assertNotNull(ContextCompat.getDrawable(activity, R.drawable.ic_aurora_launcher_art))
        assertNotNull(ContextCompat.getDrawable(activity, R.mipmap.ic_launcher))
        assertNotNull(ContextCompat.getDrawable(activity, R.mipmap.ic_launcher_round))

        val homeView = activity.supportFragmentManager.findFragmentByTag("HOME")!!.requireView()
        assertInsideScreen360(homeView, R.id.home_header, R.id.btn_home_personalize)

        // 2. Cosmic Aurora Borealis Splash Controller & Canvas choreography
        val splashOverlay = activity.findViewById<View>(R.id.splash_overlay)
        val cosmicCanvas = activity.findViewById<com.example.ui.splash.AuroraCosmicSplashView>(R.id.splash_cosmic_canvas)
        assertNotNull(cosmicCanvas)
        assertEquals("AURORA", activity.findViewById<TextView>(R.id.splash_title).text.toString())

        val testSplash = com.example.ui.splash.AuroraSplashController()
        testSplash.start(
            overlay = splashOverlay,
            logoCard = activity.findViewById(R.id.splash_logo_card),
            outerHalo = activity.findViewById(R.id.splash_halo_outer),
            innerHalo = activity.findViewById(R.id.splash_halo_inner),
            titleView = activity.findViewById(R.id.splash_title),
            subtitleView = activity.findViewById(R.id.splash_subtitle),
            bars = listOf(
                activity.findViewById(R.id.splash_bar_1),
                activity.findViewById(R.id.splash_bar_2),
                activity.findViewById(R.id.splash_bar_3)
            ),
            mode = AuroraEngineMode.PREMIUM_MODE,
            splashStyle = com.example.domain.model.AuroraSplashStyle.COSMIC_AURORA,
            cosmicCanvas = cosmicCanvas,
            hintView = activity.findViewById(R.id.splash_hint),
            onComplete = {}
        )
        assertEquals(View.VISIBLE, splashOverlay.visibility)
        testSplash.dismiss(splashOverlay, cosmicCanvas)
        ShadowLooper.idleMainLooper()
        // Instant / Gaming Extreme skips overlay immediately
        testSplash.start(
            overlay = splashOverlay,
            logoCard = activity.findViewById(R.id.splash_logo_card),
            outerHalo = activity.findViewById(R.id.splash_halo_outer),
            innerHalo = activity.findViewById(R.id.splash_halo_inner),
            titleView = activity.findViewById(R.id.splash_title),
            subtitleView = activity.findViewById(R.id.splash_subtitle),
            bars = emptyList(),
            mode = AuroraEngineMode.GAMING_EXTREME,
            splashStyle = com.example.domain.model.AuroraSplashStyle.INSTANT,
            cosmicCanvas = cosmicCanvas,
            onComplete = {}
        )
        assertEquals(View.GONE, splashOverlay.visibility)
        testSplash.cancel(splashOverlay)

        // 3. Open Personalization Studio from Settings & verify 360dp bounds + live toggles
        activity.openSettingsScreen()
        ShadowLooper.idleMainLooper()
        val settingsView = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!.requireView()
        assertInsideScreen360(settingsView, R.id.settings_cat_personalization)
        settingsView.findViewById<View>(R.id.settings_cat_personalization).performClick()
        ShadowLooper.idleMainLooper()

        val persFrag = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
            as com.example.ui.personalization.PersonalizationFragment
        val pRoot = persFrag.requireView()
        assertInsideScreen360(
            pRoot,
            R.id.pers_preview_card,
            R.id.chip_preset_polar,
            R.id.chip_preset_boreal,
            R.id.chip_accent_cyan,
            R.id.chip_accent_emerald,
            R.id.chip_backdrop_aurora,
            R.id.chip_backdrop_oled,
            R.id.chip_art_vinyl,
            R.id.chip_splash_cosmic,
            R.id.btn_pers_preview_splash,
            R.id.btn_pers_reset_all
        )

        val vm = ViewModelProvider(activity)[MainViewModel::class.java]

        fun awaitPrefs(
            timeoutMs: Long = 5_000L,
            predicate: (com.example.preferences.AuroraPrefsSnapshot) -> Boolean
        ): com.example.preferences.AuroraPrefsSnapshot {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                ShadowLooper.idleMainLooper()
                val snap = vm.prefs.value
                if (predicate(snap)) return snap
                Thread.sleep(15)
            }
            ShadowLooper.idleMainLooper()
            val last = vm.prefs.value
            assertTrue("Timed out waiting for prefs condition; last=$last", predicate(last))
            return last
        }

        // Toggle backdrop, vinyl disc, splash style, and chrome labels/mini-art
        ShadowLooper.idleMainLooper()
        pRoot.findViewById<View>(R.id.chip_backdrop_oled).performClick()
        pRoot.findViewById<View>(R.id.chip_art_vinyl).performClick()
        pRoot.findViewById<View>(R.id.chip_splash_minimal).performClick()
        pRoot.findViewById<android.widget.CompoundButton>(R.id.switch_pers_nav_labels).isChecked = false
        pRoot.findViewById<android.widget.CompoundButton>(R.id.switch_pers_mini_art).isChecked = false
        awaitPrefs {
            it.backdropStyle == com.example.domain.model.AuroraBackdropStyle.PURE_BLACK &&
                it.artworkStyle == com.example.domain.model.NowPlayingArtworkStyle.VINYL_DISC &&
                it.splashStyle == com.example.domain.model.AuroraSplashStyle.MINIMAL_GLOW &&
                !it.navLabelsVisible &&
                !it.miniArtworkVisible
        }
        ShadowLooper.idleMainLooper()

        assertEquals(View.GONE, activity.findViewById<View>(R.id.nav_home_label).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.mini_artwork).visibility)

        // Restore personalization defaults & verify
        vm.resetPersonalizationDefaults()
        val restored = awaitPrefs {
            it.accentStyle == com.example.domain.model.AuroraAccentStyle.CYAN &&
                it.backdropStyle == com.example.domain.model.AuroraBackdropStyle.AURORA_GLOW &&
                it.navLabelsVisible &&
                it.miniArtworkVisible
        }
        assertEquals(0.90f, restored.glassSurfaceAlpha, 0.01f)
        ShadowLooper.idleMainLooper()

        // 4. Settings CAT_PLAYBACK & CAT_AUDIO new controls + 360dp bounds
        activity.navigateBack()
        ShadowLooper.idleMainLooper()
        settingsView.findViewById<View>(R.id.settings_cat_playback).performClick()
        ShadowLooper.idleMainLooper()
        val pbCat = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as SettingsCategoryFragment
        val pbRoot = pbCat.requireView()
        assertInsideScreen360(
            pbRoot,
            R.id.settings_card_playback,
            R.id.chip_timer_track_end,
            R.id.chip_aud_speed_085,
            R.id.chip_aud_speed_100,
            R.id.chip_aud_speed_125,
            R.id.chip_aud_speed_150,
            R.id.switch_auto_resume_start
        )
        pbRoot.findViewById<View>(R.id.chip_aud_speed_125).performClick()
        pbRoot.findViewById<View>(R.id.chip_timer_track_end).performClick()
        pbRoot.findViewById<android.widget.CompoundButton>(R.id.switch_auto_resume_start).isChecked = false
        awaitPrefs {
            kotlin.math.abs(it.audioPlaybackSpeed - 1.25f) < 0.05f && !it.autoResumeOnStart
        }
        ShadowLooper.idleMainLooper()
        assertEquals(1.25f, vm.playbackState.value.playbackSpeed, 0.01f)
        assertTrue(vm.playbackState.value.sleepAfterCurrentTrack)

        activity.navigateBack()
        ShadowLooper.idleMainLooper()
        settingsView.findViewById<View>(R.id.settings_cat_audio).performClick()
        ShadowLooper.idleMainLooper()
        val audCat = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as SettingsCategoryFragment
        val audRoot = audCat.requireView()
        assertInsideScreen360(audRoot, R.id.settings_card_audio, R.id.switch_skip_silence)
        audRoot.findViewById<android.widget.CompoundButton>(R.id.switch_skip_silence).isChecked = true
        val snap = awaitPrefs { it.skipSilenceEnabled }
        assertEquals(1.25f, snap.audioPlaybackSpeed, 0.01f)
        assertFalse(snap.autoResumeOnStart)
        assertTrue(snap.skipSilenceEnabled)

        // Reset defaults cleanly
        vm.setAudioPlaybackSpeed(1.0f)
        vm.setAutoResumeOnStart(true)
        vm.setSkipSilenceEnabled(false)
        awaitPrefs {
            kotlin.math.abs(it.audioPlaybackSpeed - 1.0f) < 0.05f &&
                it.autoResumeOnStart &&
                !it.skipSilenceEnabled
        }
        vm.cancelSleepTimer()
        ShadowLooper.idleMainLooper()

        controller.pause().stop().destroy()
    }

    @Test
    @Config(qualifiers = "w360dp-h760dp-xhdpi")
    fun `etapa 8 massive audit, gaming dsp bypass, personalization runtime, video settings route, and ram optimization work`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        val vm = ViewModelProvider(activity)[MainViewModel::class.java]

        fun awaitPrefs(
            timeoutMs: Long = 5_000L,
            predicate: (com.example.preferences.AuroraPrefsSnapshot) -> Boolean
        ): com.example.preferences.AuroraPrefsSnapshot {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                ShadowLooper.idleMainLooper()
                val snap = vm.prefs.value
                if (predicate(snap)) return snap
                Thread.sleep(15)
            }
            ShadowLooper.idleMainLooper()
            val last = vm.prefs.value
            assertTrue("Timed out waiting for prefs condition; last=$last", predicate(last))
            return last
        }

        // 1. Legacy "video" route normalizes cleanly to CAT_VIDEO_PLAYER (never shows empty screen)
        activity.openSettingsCategoryScreen("video")
        ShadowLooper.idleMainLooper()
        val videoCatFrag = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as SettingsCategoryFragment
        assertEquals(View.VISIBLE, videoCatFrag.requireView().findViewById<View>(R.id.settings_card_video_player).visibility)
        activity.navigateBack()
        ShadowLooper.idleMainLooper()

        // 2. Live Personalization Runtime mutates corners and specular strokes while keeping RippleDrawable
        val card = GlassCard(activity)
        com.example.ui.common.AuroraPersonalizationRuntime.syncFromPrefs(
            com.example.preferences.AuroraPrefsSnapshot(
                cornerStyle = com.example.domain.model.AuroraCornerStyle.COMPACT,
                specularBordersEnabled = false,
                uiDensity = com.example.domain.model.AuroraUiDensity.COMPACT
            )
        )
        card.refreshPersonalization()
        assertTrue(card.background is RippleDrawable)
        assertEquals(13f, com.example.ui.common.AuroraPersonalizationRuntime.cardCornerRadiusDp(false), 0.01f)

        com.example.ui.common.AuroraPersonalizationRuntime.syncFromPrefs(
            com.example.preferences.AuroraPrefsSnapshot(
                cornerStyle = com.example.domain.model.AuroraCornerStyle.PILL,
                specularBordersEnabled = true,
                uiDensity = com.example.domain.model.AuroraUiDensity.SPACIOUS
            )
        )
        card.refreshPersonalization()
        assertTrue(card.background is RippleDrawable)
        assertEquals(30f, com.example.ui.common.AuroraPersonalizationRuntime.cardCornerRadiusDp(false), 0.01f)
        com.example.ui.common.AuroraPersonalizationRuntime.syncFromPrefs(com.example.preferences.AuroraPrefsSnapshot())

        // 3. StereoBalanceAudioProcessor forcedBypass performs zero-math PCM passthrough even when panned left
        val processor = com.example.playback.StereoBalanceAudioProcessor()
        processor.setBalance(-1.0f)
        processor.setForcedBypass(true)
        val input = java.nio.ByteBuffer.allocateDirect(8).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        input.putShort(1200.toShort()).putShort(2400.toShort()).putShort(3600.toShort()).putShort(4800.toShort())
        input.flip()
        processor.queueInput(input)
        val out = processor.getOutput().order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals(1200.toShort(), out.short)
        assertEquals(2400.toShort(), out.short)
        assertEquals(3600.toShort(), out.short)
        assertEquals(4800.toShort(), out.short)

        // 4. Performance settings screen shows RAM optimizer button & invokes optimizeMemoryNow cleanly
        activity.openSettingsScreen()
        ShadowLooper.idleMainLooper()
        val settingsView = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!.requireView()
        settingsView.findViewById<View>(R.id.settings_cat_performance).performClick()
        ShadowLooper.idleMainLooper()
        val perfCat = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) as SettingsCategoryFragment
        val perfRoot = perfCat.requireView()
        assertEquals(View.VISIBLE, perfRoot.findViewById<View>(R.id.settings_card_performance).visibility)
        val ramBtn = perfRoot.findViewById<View>(R.id.btn_optimize_ram_now)
        assertNotNull(ramBtn)
        assertEquals(View.VISIBLE, ramBtn.visibility)
        ramBtn.performClick()
        ShadowLooper.idleMainLooper()

        // 5. Gaming Mode switches cleanly, updates engine config & restores cleanly
        vm.setGamingProfile(GamingProfile.EXTREME)
        awaitPrefs { it.gamingProfile == GamingProfile.EXTREME }
        ShadowLooper.idleMainLooper()
        assertEquals(AuroraEngineMode.GAMING_EXTREME, vm.engineSpec.value.mode)
        assertFalse(vm.gamingConfig.value.allowBackgroundScan)
        vm.onBackground()
        ShadowLooper.idleMainLooper()

        // Restore defaults cleanly
        vm.setGamingProfile(GamingProfile.OFF)
        awaitPrefs { it.gamingProfile == GamingProfile.OFF }
        ShadowLooper.idleMainLooper()

        controller.pause().stop().destroy()
    }
}


