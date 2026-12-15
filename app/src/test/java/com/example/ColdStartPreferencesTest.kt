package com.example

import android.app.Application
import android.content.ComponentName
import android.os.Binder
import android.view.View
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.example.domain.model.AuroraAccentStyle
import com.example.domain.model.AuroraBackdropStyle
import com.example.domain.model.AuroraSplashStyle
import com.example.domain.model.GamingProfile
import com.example.domain.model.ThemePreference
import com.example.gaming.AuroraEngineMode
import com.example.presentation.MainViewModel
import com.example.service.AuroraPlaybackService
import com.example.ui.common.AuroraPersonalizationRuntime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class ColdStartPreferencesTest {

    private lateinit var app: AuroraApplication

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext() as AuroraApplication
        Shadows.shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app as Application, AuroraPlaybackService::class.java),
            Binder()
        )
    }

    @After
    fun restoreDefaults() {
        runBlocking {
            app.preferences.resetPersonalizationDefaults()
            app.preferences.setGamingProfile(GamingProfile.OFF)
        }
        MainActivity.resetLaunchSplashForTesting()
    }

    @Test
    fun `cold start applies saved light theme violet accent gaming extreme and instant splash before first frame`() {
        runBlocking {
            app.preferences.setThemePreference(ThemePreference.LIGHT)
            app.preferences.setAccentStyle(AuroraAccentStyle.VIOLET)
            app.preferences.setBackdropStyle(AuroraBackdropStyle.PURE_BLACK)
            app.preferences.setGamingProfile(GamingProfile.EXTREME)
            app.preferences.setSplashStyle(AuroraSplashStyle.INSTANT)
            app.preferences.setUiBrightness(0.75f)
            app.preferences.setNavLabelsVisible(false)
        }
        MainActivity.resetLaunchSplashForTesting()

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val vm = ViewModelProvider(activity)[MainViewModel::class.java]

        // Synchronous bootstrap before looper catch-up must already reflect persisted preferences
        assertEquals(ThemePreference.LIGHT, vm.prefs.value.themePreference)
        assertEquals(AuroraAccentStyle.VIOLET, vm.prefs.value.accentStyle)
        assertEquals(AuroraEngineMode.GAMING_EXTREME, vm.engineSpec.value.mode)
        assertEquals(AuroraAccentStyle.VIOLET, AuroraPersonalizationRuntime.accentStyle)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.splash_overlay).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.nav_home_label).visibility)
        assertEquals(0.25f, activity.findViewById<View>(R.id.ui_brightness_overlay).alpha, 0.02f)

        ShadowLooper.idleMainLooper()

        // Must NOT trigger a cold-start recreate() or lose light ink styling
        assertFalse(activity.isDestroyed)
        assertFalse(activity.isFinishing)
        assertEquals(0xFF0F172A.toInt(), activity.findViewById<TextView>(R.id.nav_home_label).currentTextColor)

        controller.pause().stop().destroy()
    }

    @Test
    fun `cold start launches cosmic splash overlay when premium mode and cosmic splash are saved`() {
        runBlocking {
            app.preferences.setThemePreference(ThemePreference.DARK)
            app.preferences.setGamingProfile(GamingProfile.OFF)
            app.preferences.setSplashStyle(AuroraSplashStyle.COSMIC_AURORA)
        }
        MainActivity.resetLaunchSplashForTesting()

        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val activity = controller.get()

        assertEquals(AuroraEngineMode.PREMIUM_MODE, ViewModelProvider(activity)[MainViewModel::class.java].engineSpec.value.mode)
        assertEquals(AuroraSplashStyle.COSMIC_AURORA, ViewModelProvider(activity)[MainViewModel::class.java].prefs.value.splashStyle)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.splash_overlay).visibility)

        controller.start().resume().visible()
        ShadowLooper.idleMainLooper()
        controller.pause().stop().destroy()
    }

    @Test
    fun `getInitialSnapshotBlocking reflects latest datastore edit immediately`() = runBlocking {
        app.preferences.setThemePreference(ThemePreference.SYSTEM)
        app.preferences.setAccentStyle(AuroraAccentStyle.GOLD)
        app.preferences.setGamingProfile(GamingProfile.BALANCED)

        val snapshot = app.preferences.getInitialSnapshotBlocking()
        assertEquals(ThemePreference.SYSTEM, snapshot.themePreference)
        assertEquals(AuroraAccentStyle.GOLD, snapshot.accentStyle)
        assertEquals(GamingProfile.BALANCED, snapshot.gamingProfile)
    }
}
