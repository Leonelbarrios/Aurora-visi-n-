package com.example.widget

import com.example.domain.model.AuroraThemePreset

data class AuroraWidgetState(
    val trackUri: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val artworkUri: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isSessionConnected: Boolean = false,
    val isStopped: Boolean = true,
    val showArtwork: Boolean = true,
    val showProgress: Boolean = true,
    val isGamingExtreme: Boolean = false,
    val themePreset: AuroraThemePreset = AuroraThemePreset.AURORA_DARK
) {
    val progressPermille: Int
        get() = if (durationMs > 0L) {
            ((positionMs.coerceIn(0L, durationMs) * 1000L) / durationMs).toInt().coerceIn(0, 1000)
        } else {
            0
        }

    companion object {
        const val MAX_WIDGET_ARTWORK_PX = 144
    }
}
