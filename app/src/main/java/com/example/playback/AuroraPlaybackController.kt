package com.example.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.example.domain.model.AuroraRepeatMode
import com.example.domain.model.InterruptionPolicy
import com.example.domain.model.PlaybackUiState
import com.example.domain.model.Track
import com.example.performance.GamingModeController
import com.example.preferences.AuroraPreferences
import com.example.service.AuroraPlaybackService
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class AuroraPlaybackController(
    private val context: Context,
    private val preferences: AuroraPreferences,
    private val gamingModeController: GamingModeController
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private var trackLookup: Map<String, Track> = emptyMap()
    private var pollJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var onTrackPlayedCallback: ((Track) -> Unit)? = null
    private var onMusicStartingCallback: (() -> Unit)? = null
    private var pendingInterruptionPolicy: InterruptionPolicy? = null
    private var pendingBalance: Float? = null
    private var pendingSkipSilence: Boolean? = null
    private var suppressNextTransitionStats: Boolean = false
    private var lastRecordedUri: String? = null
    private var lastRecordedAtMs: Long = 0L

    fun setOnTrackPlayedListener(listener: (Track) -> Unit) {
        onTrackPlayedCallback = listener
    }

    fun setOnMusicStartingListener(listener: () -> Unit) {
        onMusicStartingCallback = listener
    }

    fun updateTrackCatalog(tracks: List<Track>) {
        trackLookup = tracks.associateBy { it.contentUri }
        // Reconcile current track if restored from service
        val currentId = mediaController?.currentMediaItem?.mediaId
        if (currentId != null) {
            trackLookup[currentId]?.let { matched ->
                _state.update { it.copy(currentTrack = matched) }
            }
        }
    }

    fun connect() {
        if (controllerFuture != null) return
        val sessionToken = SessionToken(
            context,
            ComponentName(context, AuroraPlaybackService::class.java)
        )
        val future = MediaController.Builder(context, sessionToken).buildAsync()
        controllerFuture = future
        future.addListener({
            val controller = runCatching { future.get() }.getOrNull()
            if (controller != null) {
                mediaController = controller
                attachListener(controller)
                syncFromController(controller)
                pendingInterruptionPolicy?.let {
                    pendingInterruptionPolicy = null
                    syncInterruptionPolicy(it)
                }
                pendingBalance?.let {
                    pendingBalance = null
                    syncBalance(it)
                }
                pendingSkipSilence?.let {
                    pendingSkipSilence = null
                    syncSkipSilence(it)
                }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun disconnectIfIdle() {
        pollJob?.cancel()
        pollJob = null
        val controller = mediaController
        if (controller == null || !controller.isPlaying) {
            controllerFuture?.let { MediaController.releaseFuture(it) }
            controllerFuture = null
            mediaController = null
            _state.update { it.copy(isServiceConnected = false) }
        }
    }

    fun onUiVisibilityChanged(visible: Boolean) {
        gamingModeController.setUiVisibility(visible)
        if (visible) {
            mediaController?.let { syncFromController(it) }
            restartPositionPollerIfNeeded()
        } else {
            pollJob?.cancel()
            pollJob = null
        }
    }

    private fun attachListener(controller: MediaController) {
        controller.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    onMusicStartingCallback?.invoke()
                }
                _state.update { it.copy(isPlaying = isPlaying, errorMessage = null) }
                restartPositionPollerIfNeeded()
                if (!isPlaying) {
                    persistCurrentPosition(controller)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                _state.update {
                    it.copy(
                        isBuffering = playbackState == Player.STATE_BUFFERING,
                        durationMs = controller.duration.coerceAtLeast(0L)
                    )
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                syncFromController(controller)
                if (_state.value.sleepAfterCurrentTrack &&
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
                ) {
                    _state.update { it.copy(sleepAfterCurrentTrack = false) }
                    controller.pause()
                    return
                }
                if (suppressNextTransitionStats) {
                    suppressNextTransitionStats = false
                    return
                }
                val uri = mediaItem?.mediaId
                val track = uri?.let { trackLookup[it] }
                if (track != null) {
                    recordTrackPlayedOnce(track)
                    scope.launch(Dispatchers.IO) {
                        preferences.saveLastPlayback(track.contentUri, 0L)
                    }
                }
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                _state.update { it.copy(shuffleEnabled = shuffleModeEnabled) }
                scope.launch(Dispatchers.IO) {
                    preferences.setPlaybackModes(shuffleModeEnabled, _state.value.repeatMode)
                }
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                val mapped = when (repeatMode) {
                    Player.REPEAT_MODE_ONE -> AuroraRepeatMode.ONE
                    Player.REPEAT_MODE_ALL -> AuroraRepeatMode.ALL
                    else -> AuroraRepeatMode.OFF
                }
                _state.update { it.copy(repeatMode = mapped) }
                scope.launch(Dispatchers.IO) {
                    preferences.setPlaybackModes(_state.value.shuffleEnabled, mapped)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                _state.update {
                    it.copy(
                        isPlaying = false,
                        errorMessage = "No se pudo decodificar este archivo (${error.errorCodeName})."
                    )
                }
            }
        })
    }

    private fun syncFromController(controller: MediaController) {
        val count = controller.mediaItemCount
        val currentIdx = controller.currentMediaItemIndex
        val currentQueue = (0 until count).mapNotNull { idx ->
            val item = controller.getMediaItemAt(idx)
            trackLookup[item.mediaId] ?: trackFromMediaItem(item)
        }
        val activeTrack = if (currentIdx in currentQueue.indices) currentQueue[currentIdx] else null
        val repeat = when (controller.repeatMode) {
            Player.REPEAT_MODE_ONE -> AuroraRepeatMode.ONE
            Player.REPEAT_MODE_ALL -> AuroraRepeatMode.ALL
            else -> AuroraRepeatMode.OFF
        }
        _state.update {
            it.copy(
                currentTrack = activeTrack,
                queue = currentQueue,
                currentIndex = currentIdx,
                isPlaying = controller.isPlaying,
                isBuffering = controller.playbackState == Player.STATE_BUFFERING,
                positionMs = controller.currentPosition.coerceAtLeast(0L),
                durationMs = controller.duration.coerceAtLeast(activeTrack?.durationMs ?: 0L),
                shuffleEnabled = controller.shuffleModeEnabled,
                repeatMode = repeat,
                volume = controller.volume,
                playbackSpeed = controller.playbackParameters.speed.coerceIn(0.75f, 2.0f),
                isServiceConnected = true
            )
        }
        restartPositionPollerIfNeeded()
    }

    private fun trackFromMediaItem(item: MediaItem): Track {
        val meta = item.mediaMetadata
        return Track(
            id = item.mediaId.hashCode().toLong(),
            contentUri = item.mediaId,
            title = meta.title?.toString() ?: "Pista local",
            artist = meta.artist?.toString() ?: "Artista desconocido",
            album = meta.albumTitle?.toString() ?: "Álbum desconocido",
            albumId = 0L,
            durationMs = 0L,
            folderPath = "",
            folderName = "",
            genre = "",
            dateAddedSec = 0L,
            mimeType = "",
            sizeBytes = 0L,
            artworkUri = meta.artworkUri?.toString()
        )
    }

    private fun restartPositionPollerIfNeeded() {
        pollJob?.cancel()
        val controller = mediaController ?: return
        if (!controller.isPlaying || !gamingModeController.isUiVisible) return

        pollJob = scope.launch {
            while (true) {
                val interval = gamingModeController.config.value.uiPollIntervalMs
                val pos = controller.currentPosition.coerceAtLeast(0L)
                val dur = controller.duration.coerceAtLeast(_state.value.currentTrack?.durationMs ?: 0L)
                val cur = _state.value
                if (cur.positionMs != pos || cur.durationMs != dur) {
                    _state.update { it.copy(positionMs = pos, durationMs = dur) }
                }
                delay(interval)
            }
        }
    }

    fun playTracks(tracks: List<Track>, startIndex: Int = 0, startPositionMs: Long = 0L) {
        if (tracks.isEmpty()) return
        onMusicStartingCallback?.invoke()
        connect()
        val controller = mediaController
        val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)
        val mediaItems = tracks.map { it.toMediaItem() }

        if (controller != null) {
            controller.setMediaItems(mediaItems, safeIndex, startPositionMs)
            controller.prepare()
            controller.play()
            recordTrackPlayedOnce(tracks[safeIndex])
            scope.launch(Dispatchers.IO) {
                preferences.saveLastPlayback(tracks[safeIndex].contentUri, startPositionMs)
            }
        } else {
            // Defer once service connects
            scope.launch {
                var attempts = 0
                while (mediaController == null && attempts < 20) {
                    delay(50L)
                    attempts++
                }
                mediaController?.let { ready ->
                    ready.setMediaItems(mediaItems, safeIndex, startPositionMs)
                    ready.prepare()
                    ready.play()
                    recordTrackPlayedOnce(tracks[safeIndex])
                    scope.launch(Dispatchers.IO) {
                        preferences.saveLastPlayback(tracks[safeIndex].contentUri, startPositionMs)
                    }
                }
            }
        }
    }

    private fun recordTrackPlayedOnce(track: Track) {
        val now = System.currentTimeMillis()
        if (track.contentUri == lastRecordedUri && (now - lastRecordedAtMs) < 1_500L) {
            return
        }
        lastRecordedUri = track.contentUri
        lastRecordedAtMs = now
        onTrackPlayedCallback?.invoke(track)
    }

    fun restoreLastSessionIfAvailable(tracks: List<Track>, lastUri: String?, lastPosMs: Long) {
        if (lastUri == null || tracks.isEmpty()) return
        if (_state.value.currentTrack != null) return
        val index = tracks.indexOfFirst { it.contentUri == lastUri }
        if (index < 0) return

        val controller = mediaController ?: return
        if (controller.mediaItemCount == 0) {
            val mediaItems = tracks.map { it.toMediaItem() }
            suppressNextTransitionStats = true
            controller.setMediaItems(mediaItems, index, lastPosMs)
            controller.prepare()
            syncFromController(controller)
        }
    }

    fun pause() {
        val controller = mediaController ?: return
        if (controller.isPlaying || controller.playWhenReady) {
            controller.pause()
        }
    }

    fun togglePlayPause() {
        val controller = mediaController ?: return
        if (controller.isPlaying) {
            controller.pause()
        } else {
            onMusicStartingCallback?.invoke()
            when (controller.playbackState) {
                Player.STATE_IDLE -> {
                    if (controller.mediaItemCount > 0) controller.prepare()
                }
                Player.STATE_ENDED -> {
                    if (controller.mediaItemCount > 0) {
                        controller.seekToDefaultPosition(0)
                        controller.prepare()
                    }
                }
            }
            controller.play()
        }
    }

    fun next() {
        val controller = mediaController ?: return
        if (controller.playbackState == Player.STATE_IDLE && controller.mediaItemCount > 0) {
            controller.prepare()
        }
        if (controller.hasNextMediaItem()) {
            controller.seekToNextMediaItem()
        } else if (controller.mediaItemCount > 0) {
            controller.seekToDefaultPosition(0)
        }
        controller.play()
    }

    fun previous() {
        val controller = mediaController ?: return
        if (controller.playbackState == Player.STATE_IDLE && controller.mediaItemCount > 0) {
            controller.prepare()
        }
        if (controller.currentPosition > 3500L) {
            controller.seekTo(0L)
        } else if (controller.hasPreviousMediaItem()) {
            controller.seekToPreviousMediaItem()
            controller.play()
        } else if (controller.repeatMode == Player.REPEAT_MODE_ALL && controller.mediaItemCount > 0) {
            controller.seekToDefaultPosition(controller.mediaItemCount - 1)
            controller.play()
        } else {
            controller.seekTo(0L)
        }
    }

    fun seekTo(positionMs: Long) {
        val controller = mediaController ?: return
        val safe = positionMs.coerceAtLeast(0L)
        controller.seekTo(safe)
        _state.update { it.copy(positionMs = safe) }
    }

    fun toggleShuffle() {
        val controller = mediaController ?: return
        controller.shuffleModeEnabled = !controller.shuffleModeEnabled
    }

    fun cycleRepeatMode() {
        val controller = mediaController ?: return
        val nextMode = when (controller.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        controller.repeatMode = nextMode
    }

    fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        mediaController?.volume = clamped
        _state.update { it.copy(volume = clamped) }
        scope.launch(Dispatchers.IO) {
            preferences.setPlayerVolume(clamped)
        }
    }

    fun addToQueueNext(track: Track) {
        val controller = mediaController ?: return
        if (controller.mediaItemCount == 0) {
            playTracks(listOf(track), 0)
            return
        }
        val insertIndex = (controller.currentMediaItemIndex + 1).coerceAtMost(controller.mediaItemCount)
        controller.addMediaItem(insertIndex, track.toMediaItem())
        syncFromController(controller)
    }

    fun addToQueueEnd(track: Track) {
        addTracksToQueueEnd(listOf(track))
    }

    fun addTracksToQueueEnd(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        val controller = mediaController ?: return
        if (controller.mediaItemCount == 0) {
            playTracks(tracks, 0)
            return
        }
        controller.addMediaItems(tracks.map { it.toMediaItem() })
        syncFromController(controller)
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val controller = mediaController ?: return
        if (fromIndex in 0 until controller.mediaItemCount &&
            toIndex in 0 until controller.mediaItemCount &&
            fromIndex != toIndex
        ) {
            controller.moveMediaItem(fromIndex, toIndex)
            syncFromController(controller)
        }
    }

    fun removeFromQueue(index: Int) {
        val controller = mediaController ?: return
        if (index in 0 until controller.mediaItemCount) {
            controller.removeMediaItem(index)
            syncFromController(controller)
        }
    }

    fun jumpToQueueIndex(index: Int) {
        val controller = mediaController ?: return
        if (index in 0 until controller.mediaItemCount) {
            controller.seekToDefaultPosition(index)
            controller.play()
        }
    }

    fun shuffleUpcomingQueue() {
        val controller = mediaController ?: return
        val count = controller.mediaItemCount
        val nextStart = (controller.currentMediaItemIndex + 1).coerceAtLeast(0)
        if (nextStart >= count - 1) return

        val upcoming = (nextStart until count).map { controller.getMediaItemAt(it) }.shuffled()
        controller.removeMediaItems(nextStart, count)
        controller.addMediaItems(upcoming)
        syncFromController(controller)
    }

    fun clearUpcomingQueue() {
        val controller = mediaController ?: return
        val count = controller.mediaItemCount
        val nextStart = (controller.currentMediaItemIndex + 1).coerceAtLeast(0)
        if (nextStart >= count) return

        controller.removeMediaItems(nextStart, count)
        syncFromController(controller)
    }

    fun syncInterruptionPolicy(policy: InterruptionPolicy) {
        val controller = mediaController
        if (controller == null) {
            pendingInterruptionPolicy = policy
            return
        }
        val args = Bundle().apply {
            putString(AuroraPlaybackService.ARG_POLICY, policy.name)
        }
        controller.sendCustomCommand(
            SessionCommand(AuroraPlaybackService.CMD_SET_INTERRUPTION_POLICY, Bundle.EMPTY),
            args
        )
    }

    fun syncBalance(balance: Float) {
        val clamped = balance.coerceIn(-1f, 1f)
        val controller = mediaController
        if (controller == null) {
            pendingBalance = clamped
            return
        }
        val args = Bundle().apply {
            putFloat(AuroraPlaybackService.ARG_BALANCE, clamped)
        }
        controller.sendCustomCommand(
            SessionCommand(AuroraPlaybackService.CMD_SET_BALANCE, Bundle.EMPTY),
            args
        )
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.75f, 2.0f)
        mediaController?.setPlaybackSpeed(clamped)
        _state.update { it.copy(playbackSpeed = clamped) }
        scope.launch(Dispatchers.IO) {
            preferences.setAudioPlaybackSpeed(clamped)
        }
    }

    fun syncSkipSilence(enabled: Boolean) {
        val controller = mediaController
        if (controller == null) {
            pendingSkipSilence = enabled
            return
        }
        val args = Bundle().apply {
            putBoolean(AuroraPlaybackService.ARG_SKIP_SILENCE, enabled)
        }
        controller.sendCustomCommand(
            SessionCommand(AuroraPlaybackService.CMD_SET_SKIP_SILENCE, Bundle.EMPTY),
            args
        )
    }

    fun toggleSleepAfterCurrentTrack() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        val next = !_state.value.sleepAfterCurrentTrack
        _state.update {
            it.copy(
                sleepTimerRemainingMs = 0L,
                sleepAfterCurrentTrack = next
            )
        }
    }

    fun startSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        if (minutes <= 0) {
            _state.update { it.copy(sleepTimerRemainingMs = 0L, sleepAfterCurrentTrack = false) }
            return
        }
        var remainingMs = minutes * 60_000L
        _state.update { it.copy(sleepTimerRemainingMs = remainingMs, sleepAfterCurrentTrack = false) }
        sleepTimerJob = scope.launch {
            while (remainingMs > 0L) {
                delay(1000L)
                remainingMs -= 1000L
                _state.update { it.copy(sleepTimerRemainingMs = remainingMs.coerceAtLeast(0L)) }
            }
            mediaController?.pause()
            _state.update { it.copy(sleepTimerRemainingMs = 0L) }
        }
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        _state.update { it.copy(sleepTimerRemainingMs = 0L, sleepAfterCurrentTrack = false) }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    private fun persistCurrentPosition(controller: MediaController) {
        val uri = controller.currentMediaItem?.mediaId ?: return
        val pos = controller.currentPosition.coerceAtLeast(0L)
        scope.launch(Dispatchers.IO) {
            preferences.saveLastPlayback(uri, pos)
        }
    }

    private fun Track.toMediaItem(): MediaItem {
        val effectiveArt = artworkUri ?: contentUri
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(album)
            .setArtworkUri(Uri.parse(effectiveArt))
            .build()
        return MediaItem.Builder()
            .setMediaId(contentUri)
            .setUri(contentUri)
            .setMediaMetadata(metadata)
            .build()
    }
}
