package com.example.performance

import com.example.domain.model.GamingProfile
import com.example.domain.model.VisualQuality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class GamingRuntimeConfig(
    val profile: GamingProfile = GamingProfile.OFF,
    val animationsEnabled: Boolean = true,
    val artworkEnabled: Boolean = true,
    val fullControlsEnabled: Boolean = true,
    val allowBackgroundScan: Boolean = true,
    val uiPollIntervalMs: Long = 500L,
    val blurAllowed: Boolean = false
)

class GamingModeController(
    private val artworkCache: ArtworkCache
) {
    private val _config = MutableStateFlow(GamingRuntimeConfig())
    val config: StateFlow<GamingRuntimeConfig> = _config.asStateFlow()

    @Volatile
    var isUiVisible: Boolean = true
        private set

    private var currentVisualQuality: VisualQuality = VisualQuality.ULTRA_LIGHT

    fun updateVisualQuality(quality: VisualQuality) {
        currentVisualQuality = quality
        applyProfile(_config.value.profile)
    }

    fun setUiVisibility(visible: Boolean) {
        isUiVisible = visible
        if (!visible && _config.value.profile != GamingProfile.OFF) {
            // Immediately drop cached artwork when backgrounded during a game
            artworkCache.clearAll()
        }
    }

    fun applyProfile(profile: GamingProfile) {
        artworkCache.setGamingProfile(profile)
        _config.value = when (profile) {
            GamingProfile.OFF -> GamingRuntimeConfig(
                profile = GamingProfile.OFF,
                animationsEnabled = true,
                artworkEnabled = true,
                fullControlsEnabled = true,
                allowBackgroundScan = true,
                uiPollIntervalMs = 400L,
                blurAllowed = currentVisualQuality == VisualQuality.STANDARD
            )
            GamingProfile.BALANCED -> GamingRuntimeConfig(
                profile = GamingProfile.BALANCED,
                animationsEnabled = false,
                artworkEnabled = true,
                fullControlsEnabled = true,
                allowBackgroundScan = false,
                uiPollIntervalMs = 1000L,
                blurAllowed = false
            )
            GamingProfile.EXTREME -> GamingRuntimeConfig(
                profile = GamingProfile.EXTREME,
                animationsEnabled = false,
                artworkEnabled = false,
                fullControlsEnabled = false,
                allowBackgroundScan = false,
                uiPollIntervalMs = 1500L,
                blurAllowed = false
            )
        }
    }
}
