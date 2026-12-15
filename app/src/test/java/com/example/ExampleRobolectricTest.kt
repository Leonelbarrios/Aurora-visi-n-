package com.example

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.example.core.FormatUtils
import com.example.domain.model.GamingProfile
import com.example.domain.model.VisualQuality
import com.example.performance.ArtworkCache
import com.example.performance.GamingModeController
import com.example.playback.AuroraPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name matches Aurora Music Player`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Aurora Music Player", context.getString(R.string.app_name))
    }

    @Test
    fun `manifest omits prohibited privacy permissions`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val perms = info.requestedPermissions?.toSet() ?: emptySet()
        assertFalse(perms.contains(Manifest.permission.INTERNET))
        assertFalse(perms.contains(Manifest.permission.READ_CONTACTS))
        assertFalse(perms.contains(Manifest.permission.ACCESS_FINE_LOCATION))
        assertFalse(perms.contains(Manifest.permission.RECORD_AUDIO))
        assertTrue(perms.contains(Manifest.permission.READ_MEDIA_VIDEO))
        assertTrue(perms.contains(Manifest.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK))
    }

    @Test
    fun `gaming mode profiles enforce strict resource limits`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cache = ArtworkCache(context)
        val controller = GamingModeController(cache)

        controller.updateVisualQuality(VisualQuality.ULTRA_LIGHT)
        controller.applyProfile(GamingProfile.EXTREME)
        val extreme = controller.config.value
        assertFalse(extreme.animationsEnabled)
        assertFalse(extreme.artworkEnabled)
        assertFalse(extreme.allowBackgroundScan)
        assertFalse(extreme.blurAllowed)
        assertEquals(1500L, extreme.uiPollIntervalMs)

        controller.applyProfile(GamingProfile.BALANCED)
        val balanced = controller.config.value
        assertFalse(balanced.animationsEnabled)
        assertTrue(balanced.artworkEnabled)
        assertTrue(balanced.fullControlsEnabled)
        assertFalse(balanced.allowBackgroundScan)
        assertEquals(1000L, balanced.uiPollIntervalMs)

        controller.applyProfile(GamingProfile.OFF)
        val off = controller.config.value
        assertTrue(off.animationsEnabled)
        assertTrue(off.artworkEnabled)
        assertTrue(off.allowBackgroundScan)
    }

    @Test
    fun `format utils and equalizer presets are valid`() {
        assertEquals("0:00", FormatUtils.formatDuration(0L))
        assertEquals("3:25", FormatUtils.formatDuration(205_000L))
        assertEquals("1:01:05", FormatUtils.formatDuration(3_665_000L))
        assertEquals("60Hz", FormatUtils.formatFrequency(60))
        assertEquals("3.6kHz", FormatUtils.formatFrequency(3600))
        assertTrue(AuroraPresets.all.any { it.id == "gaming" })
    }
}
