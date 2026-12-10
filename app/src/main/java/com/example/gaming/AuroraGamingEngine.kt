package com.example.gaming

import com.example.domain.model.GamingProfile
import com.example.performance.GamingModeController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Aurora Gaming Engine — Three-tier resource governance for low-RAM devices (Galaxy A10 SM-A105M).
 */
enum class AuroraEngineMode {
    PREMIUM_MODE,
    GAMING_BALANCED,
    GAMING_EXTREME
}

data class GamingEngineSpec(
    val mode: AuroraEngineMode,
    val animationsEnabled: Boolean,
    val dynamicArtworkColors: Boolean,
    val liquidGlassEffects: Boolean,
    val staticArtworkOnly: Boolean,
    val artworkAllowed: Boolean,
    val fullControlsVisible: Boolean,
    val backgroundScanAllowed: Boolean,
    val uiRefreshIntervalMs: Long,
    val keepServiceOnlyWhenPlaying: Boolean
)

class AuroraGamingEngine(
    private val modeController: GamingModeController
) {
    private val _engineSpec = MutableStateFlow(specFor(AuroraEngineMode.PREMIUM_MODE))
    val engineSpec: StateFlow<GamingEngineSpec> = _engineSpec.asStateFlow()

    fun setMode(mode: AuroraEngineMode) {
        _engineSpec.value = specFor(mode)
        val mappedProfile = when (mode) {
            AuroraEngineMode.PREMIUM_MODE -> GamingProfile.OFF
            AuroraEngineMode.GAMING_BALANCED -> GamingProfile.BALANCED
            AuroraEngineMode.GAMING_EXTREME -> GamingProfile.EXTREME
        }
        modeController.applyProfile(mappedProfile)
    }

    fun syncFromProfile(profile: GamingProfile) {
        val mode = when (profile) {
            GamingProfile.OFF -> AuroraEngineMode.PREMIUM_MODE
            GamingProfile.BALANCED -> AuroraEngineMode.GAMING_BALANCED
            GamingProfile.EXTREME -> AuroraEngineMode.GAMING_EXTREME
        }
        _engineSpec.value = specFor(mode)
        if (modeController.config.value.profile != profile) {
            modeController.applyProfile(profile)
        }
    }

    companion object {
        fun specFor(mode: AuroraEngineMode): GamingEngineSpec = when (mode) {
            AuroraEngineMode.PREMIUM_MODE -> GamingEngineSpec(
                mode = AuroraEngineMode.PREMIUM_MODE,
                animationsEnabled = true,
                dynamicArtworkColors = true,
                liquidGlassEffects = true,
                staticArtworkOnly = false,
                artworkAllowed = true,
                fullControlsVisible = true,
                backgroundScanAllowed = true,
                uiRefreshIntervalMs = 400L,
                keepServiceOnlyWhenPlaying = true
            )
            AuroraEngineMode.GAMING_BALANCED -> GamingEngineSpec(
                mode = AuroraEngineMode.GAMING_BALANCED,
                animationsEnabled = false,
                dynamicArtworkColors = false,
                liquidGlassEffects = false,
                staticArtworkOnly = true,
                artworkAllowed = true,
                fullControlsVisible = true,
                backgroundScanAllowed = false,
                uiRefreshIntervalMs = 1000L,
                keepServiceOnlyWhenPlaying = true
            )
            AuroraEngineMode.GAMING_EXTREME -> GamingEngineSpec(
                mode = AuroraEngineMode.GAMING_EXTREME,
                animationsEnabled = false,
                dynamicArtworkColors = false,
                liquidGlassEffects = false,
                staticArtworkOnly = true,
                artworkAllowed = false,
                fullControlsVisible = false,
                backgroundScanAllowed = false,
                uiRefreshIntervalMs = 1500L,
                keepServiceOnlyWhenPlaying = true
            )
        }
    }
}
