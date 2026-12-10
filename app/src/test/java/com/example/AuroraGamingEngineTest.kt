package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.domain.model.GamingProfile
import com.example.gaming.AuroraEngineMode
import com.example.gaming.AuroraGamingEngine
import com.example.performance.ArtworkCache
import com.example.performance.GamingModeController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AuroraGamingEngineTest {

    @Test
    fun `gaming engine transitions cleanly across all three modes`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cache = ArtworkCache(context)
        val controller = GamingModeController(cache)
        val engine = AuroraGamingEngine(controller)

        // 1. PREMIUM_MODE
        engine.setMode(AuroraEngineMode.PREMIUM_MODE)
        val premium = engine.engineSpec.value
        assertTrue(premium.animationsEnabled)
        assertTrue(premium.dynamicArtworkColors)
        assertTrue(premium.liquidGlassEffects)
        assertEquals(GamingProfile.OFF, controller.config.value.profile)

        // 2. GAMING_BALANCED
        engine.setMode(AuroraEngineMode.GAMING_BALANCED)
        val balanced = engine.engineSpec.value
        assertFalse(balanced.animationsEnabled)
        assertFalse(balanced.liquidGlassEffects)
        assertTrue(balanced.staticArtworkOnly)
        assertTrue(balanced.fullControlsVisible)
        assertFalse(balanced.backgroundScanAllowed)
        assertEquals(1000L, balanced.uiRefreshIntervalMs)
        assertEquals(GamingProfile.BALANCED, controller.config.value.profile)

        // 3. GAMING_EXTREME
        engine.setMode(AuroraEngineMode.GAMING_EXTREME)
        val extreme = engine.engineSpec.value
        assertFalse(extreme.animationsEnabled)
        assertFalse(extreme.artworkAllowed)
        assertFalse(extreme.fullControlsVisible)
        assertFalse(extreme.backgroundScanAllowed)
        assertEquals(1500L, extreme.uiRefreshIntervalMs)
        assertEquals(GamingProfile.EXTREME, controller.config.value.profile)
    }

    @Test
    fun `xml liquid glass drawables and color tokens resolve cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(context.resources.getDrawable(R.drawable.bg_liquid_glass_card, context.theme) != null)
        assertTrue(context.resources.getDrawable(R.drawable.bg_liquid_glass_solid, context.theme) != null)
        assertEquals(0xFF07090F.toInt(), context.getColor(R.color.aurora_obsidian))
    }
}
