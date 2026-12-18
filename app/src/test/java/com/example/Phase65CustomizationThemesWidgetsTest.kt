package com.example

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Binder
import android.provider.Settings
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import com.example.domain.model.AuroraControlStyle
import com.example.domain.model.AuroraProgressStyle
import com.example.domain.model.AuroraThemePreset
import com.example.domain.model.AuroraVisualProfile
import com.example.domain.model.DynamicColorMode
import com.example.domain.model.GamingProfile
import com.example.domain.model.PlaybackUiState
import com.example.domain.model.ThemePreference
import com.example.domain.model.Track
import com.example.service.AuroraPlaybackService
import com.example.ui.common.AuroraArtworkPalette
import com.example.ui.common.AuroraPersonalizationRuntime
import com.example.ui.common.AuroraThemeResolver
import com.example.ui.personalization.PersonalizationFragment
import com.example.widget.AuroraWidgetDispatcher
import com.example.widget.AuroraWidgetRenderer
import com.example.widget.AuroraWidgetState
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase65CustomizationThemesWidgetsTest {

    private lateinit var app: AuroraApplication

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext<Application>() as AuroraApplication
        MainActivity.resetLaunchSplashForTesting()
        AuroraWidgetDispatcher.resetForTesting()
        Shadows.shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app as Application, AuroraPlaybackService::class.java),
            Binder()
        )
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        runBlocking {
            app.preferences.resetPersonalizationDefaults()
            app.preferences.setGamingProfile(GamingProfile.OFF)
        }
        app.playbackController.updateStateForTesting {
            PlaybackUiState(isServiceConnected = false)
        }
    }

    private fun resolveAttrColor(context: Context, attrRes: Int): Int {
        val tv = TypedValue()
        assertTrue("Missing attr $attrRes", context.theme.resolveAttribute(attrRes, tv, true))
        return if (tv.resourceId != 0) context.getColor(tv.resourceId) else tv.data
    }

    @Test
    fun allEightThemePresetsResolveUniqueStylesAndValidContrast() {
        val styles = mutableSetOf<Int>()
        AuroraThemePreset.entries.forEach { preset ->
            val style = AuroraThemeResolver.styleForPreset(preset)
            styles.add(style)
            assertEquals(preset.isLight, AuroraThemeResolver.isLightStyle(style))

            val themed = ContextThemeWrapper(app, style)
            val canvas = resolveAttrColor(themed, R.attr.auroraColorCanvas)
            val primaryText = resolveAttrColor(themed, R.attr.auroraColorTextPrimary)
            val secondaryText = resolveAttrColor(themed, R.attr.auroraColorTextSecondary)

            val primaryRatio = ColorUtils.calculateContrast(primaryText, canvas)
            val secondaryRatio = ColorUtils.calculateContrast(secondaryText, canvas)

            assertTrue(
                "${preset.name} primary contrast too low: $primaryRatio",
                primaryRatio >= 4.5
            )
            assertTrue(
                "${preset.name} secondary contrast too low: $secondaryRatio",
                secondaryRatio >= 4.5
            )
        }
        assertEquals("Expected 8 distinct theme styles", 8, styles.size)

        // System mode switches cleanly between light and dark preset
        assertEquals(
            R.style.Theme_AuroraMusic_Light,
            AuroraThemeResolver.resolveThemeStyle(
                ThemePreference.SYSTEM,
                AuroraThemePreset.OCEAN,
                Configuration.UI_MODE_NIGHT_NO
            )
        )
        assertEquals(
            R.style.Theme_AuroraMusic_Ocean,
            AuroraThemeResolver.resolveThemeStyle(
                ThemePreference.SYSTEM,
                AuroraThemePreset.OCEAN,
                Configuration.UI_MODE_NIGHT_YES
            )
        )
    }

    @Test
    fun themePresetAndDynamicColorPersistAndReset() = runBlocking {
        app.preferences.setThemePreset(AuroraThemePreset.OCEAN)
        app.preferences.setDynamicColorMode(DynamicColorMode.MANUAL_ACCENT)
        val coral = AuroraThemeResolver.MANUAL_SWATCHES.first { it.id == "coral" }.argb
        app.preferences.setManualAccentArgb(coral)
        app.preferences.setWidgetsShowArtwork(false)
        app.preferences.setWidgetsCompactProgress(false)
        app.preferences.setNpProgressStyle(AuroraProgressStyle.CAPSULE)
        app.preferences.setNpControlStyle(AuroraControlStyle.OUTLINED)
        app.preferences.setDecorativeIntensity(0.45f)
        app.preferences.setAnimationsEnabledPref(false)

        val snap = app.preferences.getInitialSnapshotBlocking()
        assertEquals(AuroraThemePreset.OCEAN, snap.themePreset)
        assertEquals(ThemePreference.DARK, snap.themePreference)
        assertEquals(DynamicColorMode.MANUAL_ACCENT, snap.dynamicColorMode)
        assertEquals(coral, snap.manualAccentArgb)
        assertFalse(snap.widgetsShowArtwork)
        assertFalse(snap.widgetsCompactProgress)
        assertEquals(AuroraProgressStyle.CAPSULE, snap.npProgressStyle)
        assertEquals(AuroraControlStyle.OUTLINED, snap.npControlStyle)
        assertEquals(0.45f, snap.decorativeIntensity, 0.001f)
        assertFalse(snap.animationsEnabledPref)
        assertEquals(AuroraVisualProfile.CUSTOM, snap.visualProfile)

        // Light preset syncs ThemePreference.LIGHT
        app.preferences.setThemePreset(AuroraThemePreset.AURORA_LIGHT)
        val lightSnap = app.preferences.getInitialSnapshotBlocking()
        assertEquals(ThemePreference.LIGHT, lightSnap.themePreference)

        // Reset restores defaults cleanly
        app.preferences.resetPersonalizationDefaults()
        val resetSnap = app.preferences.getInitialSnapshotBlocking()
        assertEquals(AuroraThemePreset.AURORA_DARK, resetSnap.themePreset)
        assertEquals(AuroraVisualProfile.DEFAULT, resetSnap.visualProfile)
        assertEquals(DynamicColorMode.ARTWORK_DYNAMIC, resetSnap.dynamicColorMode)
        assertTrue(resetSnap.widgetsShowArtwork)
        assertTrue(resetSnap.widgetsCompactProgress)
        assertTrue(resetSnap.animationsEnabledPref)
    }

    @Test
    fun dynamicColorPaletteManualFallbackAndContrast() {
        val darkCanvas = Color.rgb(7, 9, 15)
        val darkText = Color.rgb(244, 247, 252)
        val darkMuted = Color.rgb(148, 163, 184)

        val saturated = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(220, 40, 110))
        }
        val extracted = AuroraArtworkPalette.extract(
            bitmap = saturated,
            isLightTheme = false,
            canvasColor = darkCanvas,
            textPrimaryColor = darkText,
            textSecondaryColor = darkMuted,
            fallbackAccent = Color.rgb(56, 189, 248)
        )
        assertFalse(extracted.usedFallback)
        assertTrue(ColorUtils.calculateContrast(extracted.onControlColor, extracted.controlSurfaceColor) >= 3.0)

        // Neutral gray bitmap falls back cleanly
        val gray = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(120, 120, 120))
        }
        val grayResult = AuroraArtworkPalette.extract(
            bitmap = gray,
            isLightTheme = false,
            canvasColor = darkCanvas,
            textPrimaryColor = darkText,
            textSecondaryColor = darkMuted,
            fallbackAccent = Color.rgb(56, 189, 248)
        )
        assertTrue(grayResult.usedFallback)

        // Null bitmap uses fallback cleanly
        val nullResult = AuroraArtworkPalette.extract(
            bitmap = null,
            isLightTheme = false,
            canvasColor = darkCanvas,
            textPrimaryColor = darkText,
            textSecondaryColor = darkMuted,
            fallbackAccent = Color.rgb(56, 189, 248)
        )
        assertTrue(nullResult.usedFallback)

        // Manual accent builds checked palette without fallback flag
        val manual = AuroraArtworkPalette.buildManualAccentPalette(
            manualAccent = Color.rgb(251, 191, 36),
            isLightTheme = false,
            canvasColor = darkCanvas,
            textPrimaryColor = darkText,
            textSecondaryColor = darkMuted
        )
        assertFalse(manual.usedFallback)
        assertTrue(manual.primaryTextContrast >= 4.5)
        assertTrue(manual.controlContrast >= 3.0)
    }

    @Test
    fun visualProfilesApplyIndependentlyAndGamingExtremeGatesAnimations() = runBlocking {
        val eqBefore = app.preferences.getInitialSnapshotBlocking().let {
            Triple(it.eqEnabled, it.eqPresetId, it.eqBandLevelsMb)
        }

        listOf(
            AuroraVisualProfile.DEFAULT,
            AuroraVisualProfile.MINIMAL,
            AuroraVisualProfile.IMMERSIVE,
            AuroraVisualProfile.AMOLED,
            AuroraVisualProfile.DYNAMIC,
            AuroraVisualProfile.GAMING
        ).forEach { profile ->
            val spec = AuroraThemeResolver.specForVisualProfile(profile)
            app.preferences.applyVisualProfile(spec)
            val snap = app.preferences.getInitialSnapshotBlocking()
            assertEquals(profile, snap.visualProfile)
            assertEquals(spec.themePreset, snap.themePreset)
            assertEquals(spec.dynamicColorMode, snap.dynamicColorMode)
            assertEquals(spec.decorativeIntensity, snap.decorativeIntensity, 0.001f)
            assertEquals(spec.animationsEnabledPref, snap.animationsEnabledPref)

            // Must NOT touch EQ/DSP preferences
            assertEquals(eqBefore, Triple(snap.eqEnabled, snap.eqPresetId, snap.eqBandLevelsMb))
        }

        // Editing one field moves profile to CUSTOM without mutating preset spec
        app.preferences.setNpCompactLayout(false)
        assertEquals(
            AuroraVisualProfile.CUSTOM,
            app.preferences.getInitialSnapshotBlocking().visualProfile
        )
        assertTrue(AuroraThemeResolver.specForVisualProfile(AuroraVisualProfile.GAMING).npCompactLayout)

        // Effective animations gate respects both user pref and engine mode
        AuroraPersonalizationRuntime.syncFromPrefs(app.preferences.getInitialSnapshotBlocking())
        assertFalse(AuroraPersonalizationRuntime.effectiveAnimationsEnabled(app, engineAllows = true))
        app.preferences.setAnimationsEnabledPref(true)
        AuroraPersonalizationRuntime.syncFromPrefs(app.preferences.getInitialSnapshotBlocking())
        assertTrue(AuroraPersonalizationRuntime.effectiveAnimationsEnabled(app, engineAllows = true))
        assertFalse(AuroraPersonalizationRuntime.effectiveAnimationsEnabled(app, engineAllows = false))
    }

    @Test
    fun widgetToBinderSafeBitmapCapsAt144PxRgb565() {
        val large = Bitmap.createBitmap(1024, 768, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(20, 120, 200))
        }
        val safe = AuroraWidgetRenderer.toBinderSafeBitmap(large)
        assertNotNull(safe)
        assertEquals(Bitmap.Config.RGB_565, safe!!.config)
        assertTrue(maxOf(safe.width, safe.height) <= AuroraWidgetState.MAX_WIDGET_ARTWORK_PX)
        assertTrue(safe.allocationByteCount <= 144 * 144 * 2)

        assertNull(AuroraWidgetRenderer.toBinderSafeBitmap(null))
        val recycled = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        recycled.recycle()
        assertNull(AuroraWidgetRenderer.toBinderSafeBitmap(recycled))
    }

    @Test
    fun widget4x1And4x2RenderAllStatesSafely() {
        val art = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(56, 189, 248))
        }
        val parent = FrameLayout(app)

        // 1. Stopped / Idle
        val idleRv = AuroraWidgetRenderer.buildSmall(app, AuroraWidgetState(isStopped = true), null)
        val idleView = idleRv.apply(app, parent)
        assertEquals(
            app.getString(R.string.widget_idle_title),
            idleView.findViewById<TextView>(R.id.widget_title).text.toString()
        )
        assertEquals(
            app.getString(R.string.np_cd_play),
            idleView.findViewById<ImageView>(R.id.widget_btn_play_pause).contentDescription.toString()
        )

        // 2. Active Playing 4x2 with album, progress & artwork
        val activeState = AuroraWidgetState(
            trackUri = "content://media/external/audio/media/42",
            title = "Aurora Skies",
            artist = "Norteña Synth",
            album = "Polaris LP",
            isPlaying = true,
            positionMs = 60_000L,
            durationMs = 180_000L,
            isSessionConnected = true,
            isStopped = false,
            showArtwork = true,
            showProgress = true,
            themePreset = AuroraThemePreset.OCEAN
        )
        val largeView = AuroraWidgetRenderer.buildLarge(app, activeState, art).apply(app, parent)
        assertEquals("Aurora Skies", largeView.findViewById<TextView>(R.id.widget_title).text.toString())
        assertEquals("Norteña Synth", largeView.findViewById<TextView>(R.id.widget_artist).text.toString())
        assertEquals(View.VISIBLE, largeView.findViewById<TextView>(R.id.widget_album).visibility)
        assertEquals("Polaris LP", largeView.findViewById<TextView>(R.id.widget_album).text.toString())
        assertEquals(View.VISIBLE, largeView.findViewById<ImageView>(R.id.widget_artwork).visibility)
        val progress = largeView.findViewById<ProgressBar>(R.id.widget_progress)
        assertEquals(View.VISIBLE, progress.visibility)
        assertEquals(333, progress.progress)
        assertEquals(
            app.getString(R.string.np_cd_pause),
            largeView.findViewById<ImageView>(R.id.widget_btn_play_pause).contentDescription.toString()
        )

        // 3. Disconnected session with known track
        val discView = AuroraWidgetRenderer.buildSmall(
            app,
            activeState.copy(isPlaying = false, isSessionConnected = false),
            null
        ).apply(app, parent)
        assertTrue(
            discView.findViewById<TextView>(R.id.widget_artist).text.toString()
                .contains(app.getString(R.string.mini_status_disconnected))
        )

        // 4. Gaming Extreme hides artwork & progress and updates brand label
        val gamingView = AuroraWidgetRenderer.buildLarge(
            app,
            activeState.copy(isGamingExtreme = true),
            art
        ).apply(app, parent)
        assertEquals(View.GONE, gamingView.findViewById<ImageView>(R.id.widget_artwork).visibility)
        assertEquals(View.GONE, gamingView.findViewById<ProgressBar>(R.id.widget_progress).visibility)
        assertEquals(
            app.getString(R.string.widget_brand_gaming),
            gamingView.findViewById<TextView>(R.id.widget_brand).text.toString()
        )

        // 5. Light theme switches title to dark ink for legibility
        val lightView = AuroraWidgetRenderer.buildSmall(
            app,
            activeState.copy(themePreset = AuroraThemePreset.AURORA_LIGHT),
            null
        ).apply(app, parent)
        val lightTitleColor = lightView.findViewById<TextView>(R.id.widget_title).currentTextColor
        assertTrue(ColorUtils.calculateContrast(lightTitleColor, Color.WHITE) >= 4.5)
    }

    @Test
    fun widgetDispatcherHandlesStoppedAndInvalidActionsSafely() {
        assertFalse(AuroraWidgetDispatcher.handleAction(app, null))
        assertFalse(AuroraWidgetDispatcher.handleAction(app, "unknown.action"))
        assertTrue(AuroraWidgetDispatcher.handleAction(app, AuroraWidgetDispatcher.ACTION_PLAY_PAUSE))
        assertTrue(AuroraWidgetDispatcher.handleAction(app, AuroraWidgetDispatcher.ACTION_NEXT))
        assertTrue(AuroraWidgetDispatcher.handleAction(app, AuroraWidgetDispatcher.ACTION_PREV))
    }

    private fun awaitSnapshot(timeoutMs: Long = 3_000L, predicate: (com.example.preferences.AuroraPrefsSnapshot) -> Boolean): com.example.preferences.AuroraPrefsSnapshot {
        val deadline = System.currentTimeMillis() + timeoutMs
        var last = app.preferences.getInitialSnapshotBlocking()
        while (System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            last = app.preferences.getInitialSnapshotBlocking()
            if (predicate(last)) return last
            Thread.sleep(20)
        }
        return last
    }

    @Test
    fun personalizationFragmentPhase65ControlsPersistChanges() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()
        activity.openPersonalizationScreen()
        ShadowLooper.idleMainLooper()

        val frag = activity.supportFragmentManager.findFragmentById(R.id.fragment_container)
        assertTrue("Expected PersonalizationFragment", frag is PersonalizationFragment)
        val root = frag!!.requireView()

        // Non-recreating controls on the live view
        assertEquals(
            6,
            root.findViewById<android.widget.LinearLayout>(R.id.pers_manual_swatches_row).childCount
        )
        root.findViewById<View>(R.id.chip_dc_manual).performClick()
        val afterManual = awaitSnapshot { it.dynamicColorMode == DynamicColorMode.MANUAL_ACCENT }
        assertEquals(DynamicColorMode.MANUAL_ACCENT, afterManual.dynamicColorMode)

        root.findViewById<View>(R.id.switch_pers_np_compact).performClick()
        root.findViewById<View>(R.id.switch_pers_mini_compact).performClick()
        root.findViewById<View>(R.id.switch_pers_widget_artwork).performClick()
        root.findViewById<View>(R.id.switch_pers_widget_progress).performClick()

        val snap = awaitSnapshot {
            it.npCompactLayout && it.miniCompactMode && !it.widgetsShowArtwork && !it.widgetsCompactProgress
        }
        assertTrue(snap.npCompactLayout)
        assertTrue(snap.miniCompactMode)
        assertFalse(snap.widgetsShowArtwork)
        assertFalse(snap.widgetsCompactProgress)

        // Visual profile click changes themePreset and triggers recreate(); verify AMOLED persists cleanly
        root.findViewById<View>(R.id.chip_vp_amoled).performClick()
        val afterAmoled = awaitSnapshot {
            it.visualProfile == AuroraVisualProfile.AMOLED &&
                it.themePreset == AuroraThemePreset.AMOLED_BLACK &&
                it.miniCompactMode
        }
        assertEquals(AuroraVisualProfile.AMOLED, afterAmoled.visualProfile)
        assertEquals(AuroraThemePreset.AMOLED_BLACK, afterAmoled.themePreset)
        assertTrue(afterAmoled.miniCompactMode)

        // Open fresh host instance (simulating post-recreate UI) and switch theme preset to Ocean
        val activity2 = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()
        activity2.openPersonalizationScreen()
        ShadowLooper.idleMainLooper()
        val frag2 = activity2.supportFragmentManager.findFragmentById(R.id.fragment_container)
        assertTrue(frag2 is PersonalizationFragment)
        frag2!!.requireView().findViewById<View>(R.id.chip_tp_ocean).performClick()
        val afterOcean = awaitSnapshot { it.themePreset == AuroraThemePreset.OCEAN }
        assertEquals(AuroraThemePreset.OCEAN, afterOcean.themePreset)
    }

    @Test
    fun mainActivityAndVideoPlayerApplySelectedThemePreset() {
        runBlocking {
            app.preferences.setThemePreset(AuroraThemePreset.EMERALD)
        }
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()
        val mainCanvas = resolveAttrColor(main, R.attr.auroraColorCanvas)
        assertEquals(
            AuroraThemeResolver.previewCanvasColorForPreset(AuroraThemePreset.EMERALD),
            mainCanvas
        )

        val videoIntent = Intent(app, com.example.ui.video.VideoPlayerActivity::class.java)
        val videoController = Robolectric.buildActivity(
            com.example.ui.video.VideoPlayerActivity::class.java,
            videoIntent
        ).create()
        val videoCanvas = resolveAttrColor(videoController.get(), R.attr.auroraColorCanvas)
        assertEquals(
            AuroraThemeResolver.previewCanvasColorForPreset(AuroraThemePreset.EMERALD),
            videoCanvas
        )
        videoController.destroy()
    }
}
