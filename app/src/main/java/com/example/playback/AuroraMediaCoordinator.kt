package com.example.playback

import com.example.domain.model.ActiveMediaType
import com.example.domain.model.ActiveVideoSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coordinates mutually exclusive local playback between the music engine and video engine.
 * Rule: Starting video always pauses music if active; exiting video never auto-resumes music.
 */
class AuroraMediaCoordinator(
    private val musicController: AuroraPlaybackController
) {
    private val _activeMediaType = MutableStateFlow(ActiveMediaType.NONE)
    val activeMediaType: StateFlow<ActiveMediaType> = _activeMediaType.asStateFlow()

    private val _activeVideoSummary = MutableStateFlow<ActiveVideoSummary?>(null)
    val activeVideoSummary: StateFlow<ActiveVideoSummary?> = _activeVideoSummary.asStateFlow()

    fun onMusicPlaybackStarting() {
        _activeVideoSummary.value = null
        _activeMediaType.value = ActiveMediaType.MUSIC
    }

    fun onVideoPlaybackStarting(summary: ActiveVideoSummary) {
        musicController.pause()
        _activeVideoSummary.value = summary
        _activeMediaType.value = ActiveMediaType.VIDEO
    }

    fun updateActiveVideoSummary(summary: ActiveVideoSummary?) {
        _activeVideoSummary.value = summary
        if (summary != null) {
            _activeMediaType.value = ActiveMediaType.VIDEO
        }
    }

    fun onVideoPlaybackReleased() {
        _activeVideoSummary.value = null
        _activeMediaType.value = if (musicController.state.value.isPlaying) {
            ActiveMediaType.MUSIC
        } else {
            ActiveMediaType.NONE
        }
    }
}
