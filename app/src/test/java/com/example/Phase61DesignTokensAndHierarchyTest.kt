package com.example

import android.app.Application
import android.content.ComponentName
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.os.Binder
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import com.example.domain.model.GamingProfile
import com.example.domain.model.ThemePreference
import com.example.domain.model.Track
import com.example.domain.model.VideoFolderGroup
import com.example.domain.model.VideoItem
import com.example.performance.ArtworkCache
import com.example.service.AuroraPlaybackService
import com.example.ui.adapter.GroupAdapter
import com.example.ui.adapter.LibraryGroupItem
import com.example.ui.adapter.PlaylistPickerAdapter
import com.example.ui.adapter.QueueAdapter
import com.example.ui.adapter.TrackAdapter
import com.example.ui.adapter.VideoAdapter
import com.example.ui.adapter.VideoFolderAdapter
import com.example.ui.glass.AuroraSectionHeader
import com.example.ui.glass.AuroraTrackRow
import com.example.ui.glass.GlassCard
import com.example.ui.glass.GlassChip
import com.example.ui.glass.GlassSlider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
class Phase61DesignTokensAndHierarchyTest {

    private lateinit var app: AuroraApplication

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext<Application>() as AuroraApplication
        Shadows.shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app as Application, AuroraPlaybackService::class.java),
            Binder()
        )
        runBlocking {
            app.preferences.setThemePreference(ThemePreference.DARK)
            app.preferences.setGamingProfile(GamingProfile.OFF)
            app.preferences.setUiBrightness(1.0f)
        }
    }

    private fun resolveThemeColor(context: android.content.Context, attrRes: Int): Int {
        val tv = TypedValue()
        assertTrue("Expected theme attr to resolve", context.theme.resolveAttribute(attrRes, tv, true))
        return if (tv.resourceId != 0) context.getColor(tv.resourceId) else tv.data
    }

    private fun dpToPx(context: android.content.Context, dp: Int): Int =
        (dp * context.resources.displayMetrics.density).toInt()

    @Test
    fun `design tokens resolve properly in dark and light themes with dimens scale`() {
        val darkCtx = ContextThemeWrapper(app, R.style.Theme_AuroraMusic)
        val lightCtx = ContextThemeWrapper(app, R.style.Theme_AuroraMusic_Light)

        val darkAttrs = listOf(
            R.attr.auroraColorCanvas,
            R.attr.auroraColorCanvasSecondary,
            R.attr.auroraColorSurfaceGroup,
            R.attr.auroraColorTextDisabled,
            R.attr.auroraColorDivider,
            R.attr.auroraColorStateSuccess,
            R.attr.auroraColorStateWarning,
            R.attr.auroraColorStateWarningFill,
            R.attr.auroraColorStateError,
            R.attr.auroraColorStateErrorFill
        )
        darkAttrs.forEach { attr ->
            val darkVal = resolveThemeColor(darkCtx, attr)
            val lightVal = resolveThemeColor(lightCtx, attr)
            assertNotEquals("Token should not be fully transparent in dark theme", 0, darkVal)
            assertNotEquals("Token should not be fully transparent in light theme", 0, lightVal)
        }

        assertNotEquals(
            resolveThemeColor(darkCtx, R.attr.auroraColorCanvas),
            resolveThemeColor(lightCtx, R.attr.auroraColorCanvas)
        )
        assertNotEquals(
            resolveThemeColor(darkCtx, R.attr.auroraColorSurfaceGroup),
            resolveThemeColor(lightCtx, R.attr.auroraColorSurfaceGroup)
        )

        assertEquals(0f, darkCtx.resources.getDimension(R.dimen.aurora_elevation_flat), 0.01f)
        assertTrue(darkCtx.resources.getDimension(R.dimen.aurora_touch_target_min) > 0f)
        assertTrue(darkCtx.resources.getDimension(R.dimen.aurora_space_md) > darkCtx.resources.getDimension(R.dimen.aurora_space_sm))
        assertTrue(darkCtx.resources.getDimension(R.dimen.aurora_radius_hero) > darkCtx.resources.getDimension(R.dimen.aurora_radius_group))
    }

    @Test
    fun `typography timecode style and timers enforce tabular numerals`() {
        val themed = ContextThemeWrapper(app, R.style.Theme_AuroraMusic)
        val timecodeView = TextView(themed).apply {
            setTextAppearance(R.style.TextAppearance_Aurora_Timecode)
        }
        assertEquals("tnum", timecodeView.fontFeatureSettings)

        val npRoot = LayoutInflater.from(themed).inflate(R.layout.fragment_now_playing, null, false)
        assertEquals("tnum", npRoot.findViewById<TextView>(R.id.np_time_elapsed).fontFeatureSettings)
        assertEquals("tnum", npRoot.findViewById<TextView>(R.id.np_time_remaining).fontFeatureSettings)

        val trackRoot = LayoutInflater.from(themed).inflate(R.layout.item_track, null, false)
        assertEquals("tnum", trackRoot.findViewById<TextView>(R.id.track_duration).fontFeatureSettings)

        val vpRoot = LayoutInflater.from(themed).inflate(R.layout.activity_video_player, null, false)
        assertEquals("tnum", vpRoot.findViewById<TextView>(R.id.vp_time_current).fontFeatureSettings)
        assertEquals("tnum", vpRoot.findViewById<TextView>(R.id.vp_time_total).fontFeatureSettings)
    }

    @Test
    fun `repetitive rows and embedded groups decouple from GlassCard with flat zero elevation`() {
        val themed = ContextThemeWrapper(app, R.style.Theme_AuroraMusic)
        val inflater = LayoutInflater.from(themed)
        val cache = ArtworkCache(app)

        // 1. AuroraTrackRow extends LinearLayout (NOT GlassCard) with static RippleDrawable background
        val track = Track(
            id = 1L,
            contentUri = "content://media/external/audio/media/1",
            title = "Aurora Dusk",
            artist = "Neon Pulse",
            album = "Skyline",
            albumId = 2L,
            durationMs = 198_000L,
            folderPath = "/Music",
            folderName = "Music",
            genre = "Electronic",
            dateAddedSec = 100L,
            mimeType = "audio/mpeg",
            sizeBytes = 5_000_000L
        )
        val trackAdapter = TrackAdapter(
            artworkCache = cache,
            onTrackClick = { _, _ -> },
            onToggleFavorite = {},
            onPlayNext = {},
            onAddToPlaylist = {}
        ).apply {
            currentTrackUri = track.contentUri
        }
        trackAdapter.submitList(listOf(track))
        val rv = RecyclerView(themed).apply { layoutManager = LinearLayoutManager(themed) }
        val trackHolder = trackAdapter.onCreateViewHolder(rv, 0)
        trackAdapter.onBindViewHolder(trackHolder, 0)

        val trackRow = trackHolder.itemView
        assertTrue(trackRow is AuroraTrackRow)
        assertTrue(trackRow is LinearLayout)
        assertFalse("AuroraTrackRow must not inherit GlassCard", trackRow is GlassCard)
        assertEquals(0f, trackRow.elevation, 0.01f)
        assertTrue("Expected static RippleDrawable on Level 2 row", trackRow.background is RippleDrawable)
        assertTrue("Current track row must preserve selected state", trackRow.isSelected)

        // Queue row also decoupled from GlassCard
        val queueAdapter = QueueAdapter(onSelectIndex = {}, artworkCache = cache)
        queueAdapter.submitList(listOf(track))
        val queueHolder = queueAdapter.onCreateViewHolder(rv, 0)
        queueAdapter.onBindViewHolder(queueHolder, 0)
        assertFalse(queueHolder.itemView is GlassCard)
        assertTrue(queueHolder.itemView.background is RippleDrawable)

        // 2. Group row mode uses flat LinearLayout while Grid keeps card
        val groupAdapter = GroupAdapter(cache, onGroupClick = {}, onGroupPlay = {})
        groupAdapter.isGridMode = false
        groupAdapter.submitList(
            listOf(
                LibraryGroupItem("g1", "Synthwave", "4 canciones", R.drawable.ic_album, tracks = listOf(track))
            )
        )
        val groupHolder = groupAdapter.onCreateViewHolder(rv, GroupAdapter.VIEW_TYPE_ROW)
        assertTrue(groupHolder.itemView is LinearLayout)
        assertFalse("item_group_row must not use GlassCard", groupHolder.itemView is GlassCard)
        assertEquals(0f, groupHolder.itemView.elevation, 0.01f)

        // 3. Video list row & folder row use flat LinearLayout
        val videoAdapter = VideoAdapter(
            artworkCache = cache,
            onVideoClick = {},
            onPlayFromStart = {},
            onResume = {},
            onToggleFavorite = {},
            onAddToCollection = {},
            onShowInfo = {},
            onShare = {},
            onDelete = {}
        ).apply { isGridMode = false }
        videoAdapter.submitList(
            listOf(
                VideoItem(
                    id = 5L,
                    contentUri = "content://media/external/video/media/5",
                    title = "Concert 1080p",
                    displayName = "concert.mp4",
                    folderPath = "/Movies",
                    folderName = "Movies",
                    durationMs = 60_000L,
                    width = 1920,
                    height = 1080,
                    sizeBytes = 25_000_000L,
                    dateAddedSec = 200L,
                    mimeType = "video/mp4"
                )
            )
        )
        val videoHolder = videoAdapter.onCreateViewHolder(rv, VideoAdapter.VIEW_TYPE_LIST)
        assertTrue(videoHolder.itemView is LinearLayout)
        assertFalse("item_video_list must not use GlassCard", videoHolder.itemView is GlassCard)
        assertEquals(0f, videoHolder.itemView.elevation, 0.01f)

        val folderAdapter = VideoFolderAdapter(onFolderClick = {}, onRemoveSafFolder = {})
        val folderHolder = folderAdapter.onCreateViewHolder(rv, 0)
        assertFalse("item_video_folder must not use GlassCard", folderHolder.itemView is GlassCard)
        assertEquals(0f, folderHolder.itemView.elevation, 0.01f)

        // 4. Embedded Level 1 containers are vertical/horizontal LinearLayouts with 0 elevation
        val eqBandView = inflater.inflate(R.layout.item_eq_band, null, false)
        assertFalse("item_eq_band must not use GlassCard", eqBandView is GlassCard)
        assertEquals(0f, eqBandView.elevation, 0.01f)

        val eqView = inflater.inflate(R.layout.fragment_equalizer, null, false)
        val eqBanner = eqView.findViewById<View>(R.id.eq_status_banner) as LinearLayout
        val eqEffects = eqView.findViewById<View>(R.id.eq_effects_card) as LinearLayout
        assertFalse(eqBanner is GlassCard)
        assertFalse(eqEffects is GlassCard)
        assertEquals(LinearLayout.VERTICAL, eqBanner.orientation)
        assertEquals(LinearLayout.VERTICAL, eqEffects.orientation)

        val settingsView = inflater.inflate(R.layout.fragment_settings_category, null, false)
        val settingsCards = listOf(
            R.id.settings_card_appearance,
            R.id.settings_card_playback,
            R.id.settings_card_audio,
            R.id.settings_card_video_player,
            R.id.settings_card_video_library,
            R.id.settings_card_gaming,
            R.id.settings_card_library,
            R.id.settings_card_notifications,
            R.id.settings_card_performance,
            R.id.settings_card_storage,
            R.id.settings_card_about
        )
        settingsCards.forEach { cardId ->
            val card = settingsView.findViewById<View>(cardId) as LinearLayout
            assertFalse("Settings group should not be GlassCard", card is GlassCard)
            assertEquals("Settings group must preserve vertical orientation", LinearLayout.VERTICAL, card.orientation)
            assertEquals(0f, card.elevation, 0.01f)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h760dp-xhdpi")
    fun `remediated touch targets measure at least 48dp and keep now playing above the fold`() {
        val themed = ContextThemeWrapper(app, R.style.Theme_AuroraMusic)
        val minTouchPx = dpToPx(themed, 48)
        val widthPx = themed.resources.displayMetrics.widthPixels
        val heightPx = themed.resources.displayMetrics.heightPixels

        val chip = GlassChip(themed).apply { setLabel("Todo") }
        val slider = GlassSlider(themed)
        val sectionHeader = AuroraSectionHeader(themed).apply {
            setTitle("Recientes")
            setAction("Ver todo") {}
        }
        assertTrue(chip.minimumHeight >= minTouchPx)
        assertTrue(chip.minimumWidth >= minTouchPx)
        assertTrue(slider.minimumHeight >= minTouchPx)
        assertTrue(sectionHeader.minimumHeight >= minTouchPx)

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        activity.openNowPlayingScreen()
        ShadowLooper.idleMainLooper()
        val npView = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)!!.requireView()
        npView.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
        )
        npView.layout(0, 0, widthPx, heightPx)

        val formatBadge = npView.findViewById<View>(R.id.np_format_badge)
        val speedBadge = npView.findViewById<View>(R.id.np_speed_badge)
        val npSeekbar = npView.findViewById<View>(R.id.np_seekbar)
        val timeRemaining = npView.findViewById<View>(R.id.np_time_remaining)
        val bottomDock = npView.findViewById<View>(R.id.np_bottom_actions)

        assertTrue("np_format_badge height=${formatBadge.height} < $minTouchPx", formatBadge.height >= minTouchPx)
        assertTrue("np_format_badge width=${formatBadge.width} < $minTouchPx", formatBadge.width >= minTouchPx)
        assertTrue("np_speed_badge height=${speedBadge.height} < $minTouchPx", speedBadge.height >= minTouchPx)
        assertTrue("np_speed_badge width=${speedBadge.width} < $minTouchPx", speedBadge.width >= minTouchPx)
        assertTrue("np_seekbar height=${npSeekbar.height} < $minTouchPx", npSeekbar.height >= minTouchPx)
        assertTrue("np_time_remaining height=${timeRemaining.height} < $minTouchPx", timeRemaining.height >= minTouchPx)
        assertTrue("np_time_remaining width=${timeRemaining.width} < $minTouchPx", timeRemaining.width >= minTouchPx)

        val dockLoc = IntArray(2)
        val rootLoc = IntArray(2)
        bottomDock.getLocationOnScreen(dockLoc)
        npView.getLocationOnScreen(rootLoc)
        val relBottom = (dockLoc[1] - rootLoc[1]) + bottomDock.height
        assertTrue("Now Playing bottom dock ($relBottom px) must fit inside $heightPx px", relBottom in 1..heightPx)

        // Check Control Center & Audio sheet & VideoPlayer seekbars measure >= 48dp
        val ccRoot = LayoutInflater.from(themed).inflate(R.layout.sheet_aurora_control_center, null, false)
        ccRoot.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        ccRoot.layout(0, 0, ccRoot.measuredWidth, ccRoot.measuredHeight)
        assertTrue(ccRoot.findViewById<View>(R.id.cc_track_header).measuredHeight >= minTouchPx)
        assertTrue(ccRoot.findViewById<View>(R.id.cc_slider_volume).measuredHeight >= minTouchPx)
        assertTrue(ccRoot.findViewById<View>(R.id.cc_slider_brightness).measuredHeight >= minTouchPx)

        val audioSheet = LayoutInflater.from(themed).inflate(R.layout.sheet_now_playing_audio, null, false)
        audioSheet.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        audioSheet.layout(0, 0, audioSheet.measuredWidth, audioSheet.measuredHeight)
        assertTrue(audioSheet.findViewById<View>(R.id.np_sheet_volume_seekbar).measuredHeight >= minTouchPx)

        val vpRoot = LayoutInflater.from(themed).inflate(R.layout.activity_video_player, null, false)
        vpRoot.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
        )
        vpRoot.layout(0, 0, widthPx, heightPx)
        assertTrue(vpRoot.findViewById<View>(R.id.vp_seekbar).measuredHeight >= minTouchPx)

        controller.pause().stop().destroy()
    }
}
