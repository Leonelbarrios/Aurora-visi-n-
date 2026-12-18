package com.example.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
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
import com.example.stats.ListeningDelta
import com.example.stats.ListeningSessionTracker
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
    private data class PendingPlayRequest(
        val tracks: List<Track>,
        val startIndex: Int,
        val startPositionMs: Long
    )

    private data class PendingSessionRestore(
        val tracks: List<Track>,
        val lastUri: String,
        val lastPosMs: Long
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private var playerListener: Player.Listener? = null

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private var trackLookup: Map<String, Track> = emptyMap()
    private var pollJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var onTrackPlayedCallback: ((Track) -> Unit)? = null
    private var onListeningDeltaCallback: ((ListeningDelta) -> Unit)? = null
    private var onMusicStartingCallback: (() -> Unit)? = null

    private val listeningTracker = ListeningSessionTracker { delta ->
        onListeningDeltaCallback?.invoke(delta)
    }

    private var pendingInterruptionPolicy: InterruptionPolicy? = null
    private var pendingBalance: Float? = null
    private var pendingSkipSilence: Boolean? = null
    private var pendingVolume: Float? = null
    private var pendingPlaybackSpeed: Float? = null
    private var pendingPlayRequest: PendingPlayRequest? = null
    private var pendingSessionRestore: PendingSessionRestore? = null
    private var pendingControllerAction: ((MediaController) -> Unit)? = null

    private var suppressNextTransitionStats: Boolean = false
    private var lastRecordedUri: String? = null
    private var lastRecordedAtMs: Long = 0L

    fun setOnTrackPlayedListener(listener: (Track) -> Unit) {
        onTrackPlayedCallback = listener
    }

    fun setOnListeningDeltaListener(listener: (ListeningDelta) -> Unit) {
        onListeningDeltaCallback = listener
    }

    fun setOnMusicStartingListener(listener: () -> Unit) {
        onMusicStartingCallback = listener
    }

    fun updateTrackCatalog(tracks: List<Track>) {
        trackLookup = tracks.associateBy { it.contentUri }
        val currentId = mediaController?.currentMediaItem?.mediaId
        if (currentId != null) {
            trackLookup[currentId]?.let { matched ->
                _state.update { it.copy(currentTrack = matched) }
            }
        }
    }

    fun connect() {
        val current = mediaController
        if (current != null && current.isConnected) return
        if (controllerFuture != null) return

        val sessionToken = SessionToken(
            context,
            ComponentName(context, AuroraPlaybackService::class.java)
        )
        val future = MediaController.Builder(context, sessionToken)
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(controller: MediaController) {
                    handleControllerDisconnected(controller)
                }
            })
            .buildAsync()
        controllerFuture = future
        future.addListener({
            val controller = runCatching { future.get() }.getOrNull()
            if (controller != null && controller.isConnected) {
                if (controllerFuture !== future) {
                    runCatching { controller.release() }
                    return@addListener
                }
                mediaController = controller
                attachListener(controller)
                syncFromController(controller)
                flushPendingStateAndActions(controller)
            } else {
                if (controllerFuture === future) {
                    controllerFuture = null
                    mediaController = null
                }
                _state.update { it.copy(isServiceConnected = false) }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun handleControllerDisconnected(disconnected: MediaController) {
        listeningTracker.onStopOrDisconnect()
        pollJob?.cancel()
        pollJob = null
        playerListener?.let { listener ->
            runCatching { disconnected.removeListener(listener) }
        }
        playerListener = null
        if (mediaController === disconnected || controllerFuture != null) {
            mediaController = null
            controllerFuture = null
        }
        _state.update {
            it.copy(
                isPlaying = false,
                isBuffering = false,
                isEnded = false,
                isServiceConnected = false
            )
        }
    }

    private fun flushPendingStateAndActions(controller: MediaController) {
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
        pendingVolume?.let { vol ->
            pendingVolume = null
            controller.volume = vol
        }
        pendingPlaybackSpeed?.let { speed ->
            pendingPlaybackSpeed = null
            controller.setPlaybackSpeed(speed)
        }

        val deferredPlay = pendingPlayRequest
        if (deferredPlay != null) {
            pendingPlayRequest = null
            pendingSessionRestore = null
            pendingControllerAction = null
            executePlayTracks(
                controller = controller,
                tracks = deferredPlay.tracks,
                startIndex = deferredPlay.startIndex,
                startPositionMs = deferredPlay.startPositionMs
            )
            return
        }

        val deferredAction = pendingControllerAction
        if (deferredAction != null) {
            pendingControllerAction = null
            deferredAction.invoke(controller)
            return
        }

        val deferredRestore = pendingSessionRestore
        if (deferredRestore != null) {
            pendingSessionRestore = null
            executeRestoreSession(
                controller = controller,
                tracks = deferredRestore.tracks,
                lastUri = deferredRestore.lastUri,
                lastPosMs = deferredRestore.lastPosMs
            )
        }
    }

    private fun withConnectedController(action: (MediaController) -> Unit) {
        val controller = mediaController
        if (controller != null && controller.isConnected) {
            action(controller)
        } else {
            pendingControllerAction = action
            connect()
        }
    }

    fun disconnectIfIdle() {
        pollJob?.cancel()
        pollJob = null
        val controller = mediaController
        if (controller == null || !controller.isConnected || !controller.isPlaying) {
            controller?.let { c ->
                playerListener?.let { l -> runCatching { c.removeListener(l) } }
            }
            playerListener = null
            controllerFuture?.let { MediaController.releaseFuture(it) }
            controllerFuture = null
            mediaController = null
            _state.update { it.copy(isServiceConnected = false) }
        }
    }

    fun onUiVisibilityChanged(visible: Boolean) {
        gamingModeController.setUiVisibility(visible)
        if (visible) {
            mediaController?.takeIf { it.isConnected }?.let { syncFromController(it) }
            restartPositionPollerIfNeeded()
        } else {
            pollJob?.cancel()
            pollJob = null
        }
    }

    private fun attachListener(controller: MediaController) {
        playerListener?.let { old -> runCatching { controller.removeListener(old) } }
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    onMusicStartingCallback?.invoke()
                }
                val currentUri = controller.currentMediaItem?.mediaId ?: _state.value.currentTrack?.contentUri
                val dur = controller.duration.coerceAtLeast(_state.value.currentTrack?.durationMs ?: 0L)
                if (currentUri != null) {
                    listeningTracker.onTrackSelected(
                        uri = currentUri,
                        durationMs = dur,
                        playing = isPlaying,
                        buffering = controller.playbackState == Player.STATE_BUFFERING
                    )
                } else {
                    listeningTracker.onIsPlayingChanged(isPlaying)
                }
                _state.update {
                    it.copy(
                        isPlaying = isPlaying,
                        isEnded = if (isPlaying) false else it.isEnded,
                        errorMessage = if (isPlaying) null else it.errorMessage
                    )
                }
                restartPositionPollerIfNeeded()
                if (!isPlaying) {
                    persistCurrentPosition(controller)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val ended = playbackState == Player.STATE_ENDED
                val buffering = playbackState == Player.STATE_BUFFERING
                val dur = controller.duration.coerceAtLeast(_state.value.currentTrack?.durationMs ?: 0L)
                listeningTracker.onDurationKnown(dur)
                listeningTracker.onBufferingChanged(buffering)
                _state.update {
                    it.copy(
                        isBuffering = buffering,
                        isEnded = ended,
                        durationMs = dur
                    )
                }
                if (ended) {
                    listeningTracker.onTrackEnded()
                    pollJob?.cancel()
                    pollJob = null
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
                val dur = controller.duration.coerceAtLeast(track?.durationMs ?: 0L)
                listeningTracker.onTrackSelected(
                    uri = uri,
                    durationMs = dur,
                    playing = controller.isPlaying,
                    buffering = controller.playbackState == Player.STATE_BUFFERING
                )
                if (track != null) {
                    // Only save last playback here; playCount/listening_events are recorded accurately by ListeningSessionTracker
                    if (onListeningDeltaCallback == null) {
                        recordTrackPlayedOnce(track)
                    }
                    scope.launch(Dispatchers.IO) {
                        preferences.saveLastPlayback(
                            uri = track.contentUri,
                            positionMs = 0L,
                            title = track.title,
                            artist = track.artist,
                            album = track.album,
                            artworkUri = track.artworkUri
                        )
                    }
                }
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                _state.update { it.copy(shuffleEnabled = shuffleModeEnabled) }
                scope.launch(Dispatchers.IO) {
                    preferences.setShuffleEnabled(shuffleModeEnabled)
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
                    preferences.setRepeatMode(mapped)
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
        }
        playerListener = listener
        controller.addListener(listener)
    }

    private fun syncFromController(controller: MediaController) {
        if (!controller.isConnected) return
        val count = controller.mediaItemCount
        val currentIdx = controller.currentMediaItemIndex
        val currentQueue = (0 until count).map { idx ->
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
                isEnded = controller.playbackState == Player.STATE_ENDED,
                positionMs = controller.currentPosition.coerceAtLeast(0L),
                durationMs = controller.duration.coerceAtLeast(activeTrack?.durationMs ?: 0L),
                shuffleEnabled = controller.shuffleModeEnabled,
                repeatMode = repeat,
                volume = pendingVolume ?: controller.volume,
                playbackSpeed = pendingPlaybackSpeed ?: controller.playbackParameters.speed.coerceIn(0.75f, 2.0f),
                isServiceConnected = true
            )
        }
        restartPositionPollerIfNeeded()
    }

    @OptIn(UnstableApi::class)
    private fun trackFromMediaItem(item: MediaItem): Track {
        val meta = item.mediaMetadata
        return Track(
            id = item.mediaId.hashCode().toLong(),
            contentUri = item.mediaId,
            title = meta.title?.toString() ?: "Pista local",
            artist = meta.artist?.toString() ?: "Artista desconocido",
            album = meta.albumTitle?.toString() ?: "Álbum desconocido",
            albumId = 0L,
            durationMs = (meta.durationMs ?: 0L).coerceAtLeast(0L),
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
        if (!controller.isConnected || !controller.isPlaying || !gamingModeController.isUiVisible) return

        pollJob = scope.launch {
            while (true) {
                val interval = gamingModeController.config.value.uiPollIntervalMs
                val pos = controller.currentPosition.coerceAtLeast(0L)
                val dur = controller.duration.coerceAtLeast(_state.value.currentTrack?.durationMs ?: 0L)
                listeningTracker.onDurationKnown(dur)
                listeningTracker.onHeartbeatTick()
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
        val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)
        pendingSessionRestore = null
        pendingControllerAction = null
        _state.update { it.copy(errorMessage = null, isEnded = false) }

        val controller = mediaController
        if (controller != null && controller.isConnected) {
            pendingPlayRequest = null
            executePlayTracks(controller, tracks, safeIndex, startPositionMs)
        } else {
            pendingPlayRequest = PendingPlayRequest(tracks, safeIndex, startPositionMs)
            connect()
        }
    }

    private fun executePlayTracks(
        controller: MediaController,
        tracks: List<Track>,
        startIndex: Int,
        startPositionMs: Long
    ) {
        val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)
        val mediaItems = tracks.map { it.toMediaItem() }
        val activeTrack = tracks[safeIndex]
        suppressNextTransitionStats = true
        controller.setMediaItems(mediaItems, safeIndex, startPositionMs)
        controller.prepare()
        controller.play()
        if (onListeningDeltaCallback == null) {
            recordTrackPlayedOnce(activeTrack)
        }
        scope.launch(Dispatchers.IO) {
            preferences.saveLastPlayback(
                uri = activeTrack.contentUri,
                positionMs = startPositionMs,
                title = activeTrack.title,
                artist = activeTrack.artist,
                album = activeTrack.album,
                artworkUri = activeTrack.artworkUri
            )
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
        if (_state.value.currentTrack != null || pendingPlayRequest != null) return
        if (tracks.none { it.contentUri == lastUri }) return

        val controller = mediaController
        if (controller == null || !controller.isConnected) {
            pendingSessionRestore = PendingSessionRestore(tracks, lastUri, lastPosMs)
            connect()
            return
        }
        executeRestoreSession(controller, tracks, lastUri, lastPosMs)
    }

    private fun executeRestoreSession(
        controller: MediaController,
        tracks: List<Track>,
        lastUri: String,
        lastPosMs: Long
    ) {
        if (_state.value.currentTrack != null || controller.mediaItemCount > 0) return
        val index = tracks.indexOfFirst { it.contentUri == lastUri }
        if (index < 0) return
        val mediaItems = tracks.map { it.toMediaItem() }
        suppressNextTransitionStats = true
        controller.setMediaItems(mediaItems, index, lastPosMs.coerceAtLeast(0L))
        controller.prepare()
        syncFromController(controller)
    }

    fun pause() {
        pendingPlayRequest = null
        val controller = mediaController ?: return
        if (controller.isConnected && (controller.isPlaying || controller.playWhenReady)) {
            controller.pause()
        }
    }

    fun togglePlayPause() {
        withConnectedController { controller ->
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
                    Player.STATE_BUFFERING, Player.STATE_READY -> Unit
                }
                controller.play()
            }
        }
    }

    fun next() {
        withConnectedController { controller ->
            onMusicStartingCallback?.invoke()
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
    }

    fun previous() {
        withConnectedController { controller ->
            onMusicStartingCallback?.invoke()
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
    }

    fun seekTo(positionMs: Long) {
        val safe = positionMs.coerceAtLeast(0L)
        listeningTracker.onSeek()
        _state.update { it.copy(positionMs = safe, isEnded = false) }
        withConnectedController { controller ->
            controller.seekTo(safe)
        }
    }

    fun toggleShuffle() {
        withConnectedController { controller ->
            controller.shuffleModeEnabled = !controller.shuffleModeEnabled
        }
    }

    fun cycleRepeatMode() {
        withConnectedController { controller ->
            val nextMode = when (controller.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
            controller.repeatMode = nextMode
        }
    }

    fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        _state.update { it.copy(volume = clamped) }
        val controller = mediaController
        if (controller != null && controller.isConnected) {
            pendingVolume = null
            controller.volume = clamped
        } else {
            pendingVolume = clamped
            connect()
        }
        scope.launch(Dispatchers.IO) {
            preferences.setPlayerVolume(clamped)
        }
    }

    fun addToQueueNext(track: Track) {
        withConnectedController { controller ->
            if (controller.mediaItemCount == 0) {
                executePlayTracks(controller, listOf(track), 0, 0L)
            } else {
                val insertIndex = (controller.currentMediaItemIndex + 1).coerceAtMost(controller.mediaItemCount)
                controller.addMediaItem(insertIndex, track.toMediaItem())
                syncFromController(controller)
            }
        }
    }

    fun addToQueueEnd(track: Track) {
        addTracksToQueueEnd(listOf(track))
    }

    fun addTracksToQueueEnd(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        withConnectedController { controller ->
            if (controller.mediaItemCount == 0) {
                executePlayTracks(controller, tracks, 0, 0L)
            } else {
                controller.addMediaItems(tracks.map { it.toMediaItem() })
                syncFromController(controller)
            }
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val controller = mediaController ?: return
        if (!controller.isConnected) return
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
        if (!controller.isConnected) return
        if (index in 0 until controller.mediaItemCount) {
            controller.removeMediaItem(index)
            syncFromController(controller)
        }
    }

    fun jumpToQueueIndex(index: Int) {
        withConnectedController { controller ->
            if (index in 0 until controller.mediaItemCount) {
                onMusicStartingCallback?.invoke()
                controller.seekToDefaultPosition(index)
                controller.play()
            }
        }
    }

    fun shuffleUpcomingQueue() {
        val controller = mediaController ?: return
        if (!controller.isConnected) return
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
        if (!controller.isConnected) return
        val count = controller.mediaItemCount
        val nextStart = (controller.currentMediaItemIndex + 1).coerceAtLeast(0)
        if (nextStart >= count) return

        controller.removeMediaItems(nextStart, count)
        syncFromController(controller)
    }

    fun syncInterruptionPolicy(policy: InterruptionPolicy) {
        val controller = mediaController
        if (controller == null || !controller.isConnected) {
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
        if (controller == null || !controller.isConnected) {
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
        _state.update { it.copy(playbackSpeed = clamped) }
        val controller = mediaController
        if (controller != null && controller.isConnected) {
            pendingPlaybackSpeed = null
            controller.setPlaybackSpeed(clamped)
        } else {
            pendingPlaybackSpeed = clamped
            connect()
        }
        scope.launch(Dispatchers.IO) {
            preferences.setAudioPlaybackSpeed(clamped)
        }
    }

    fun syncSkipSilence(enabled: Boolean) {
        val controller = mediaController
        if (controller == null || !controller.isConnected) {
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
            mediaController?.takeIf { it.isConnected }?.pause()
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

    @androidx.annotation.VisibleForTesting
    internal fun isPositionPollerActiveForTesting(): Boolean = pollJob?.isActive == true

    @androidx.annotation.VisibleForTesting
    internal fun hasActivePlayerListenerForTesting(): Boolean = playerListener != null && mediaController != null

    @androidx.annotation.VisibleForTesting
    internal fun updateStateForTesting(transform: (PlaybackUiState) -> PlaybackUiState) {
        _state.update(transform)
    }

    private fun persistCurrentPosition(controller: MediaController) {
        val item = controller.currentMediaItem ?: return
        val uri = item.mediaId.takeIf { it.isNotBlank() } ?: return
        val pos = controller.currentPosition.coerceAtLeast(0L)
        val meta = item.mediaMetadata
        scope.launch(Dispatchers.IO) {
            preferences.saveLastPlayback(
                uri = uri,
                positionMs = pos,
                title = meta.title?.toString(),
                artist = meta.artist?.toString(),
                album = meta.albumTitle?.toString(),
                artworkUri = meta.artworkUri?.toString()
            )
        }
    }

    @OptIn(UnstableApi::class)
    private fun Track.toMediaItem(): MediaItem {
        val effectiveArt = artworkUri ?: contentUri
        val metaBuilder = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(album)
            .setArtworkUri(Uri.parse(effectiveArt))
        if (durationMs > 0L) {
            metaBuilder.setDurationMs(durationMs)
        }
        return MediaItem.Builder()
            .setMediaId(contentUri)
            .setUri(contentUri)
            .setMediaMetadata(metaBuilder.build())
            .build()
    }
}
