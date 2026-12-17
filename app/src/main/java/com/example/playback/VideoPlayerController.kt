package com.example.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.annotation.VisibleForTesting
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.core.net.toUri
import com.example.core.DeviceTierHelper
import com.example.domain.model.ActiveVideoSummary
import com.example.domain.model.GamingProfile
import com.example.domain.model.VideoAspectMode
import com.example.domain.model.VideoItem
import com.example.domain.repository.VideoRepository
import com.example.performance.GamingModeController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.FileNotFoundException
import java.util.Locale

enum class VideoErrorType {
    NONE,
    FILE_MISSING,
    PERMISSION_REVOKED,
    UNSUPPORTED_FORMAT,
    PLAYBACK_ERROR
}

data class VideoPlayerTrackOption(
    val id: String,
    val mediaTrackGroup: TrackGroup,
    val trackIndex: Int,
    val label: String,
    val detail: String,
    val isSelected: Boolean
)

data class VideoTrackDiagnostics(
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val videoMime: String = "",
    val frameRate: Float = 0f,
    val videoBitrate: Int = 0,
    val audioMime: String = "",
    val audioChannels: Int = 0,
    val audioSampleRate: Int = 0,
    val externalSubtitleName: String? = null
)

data class VideoPlayerUiState(
    val video: VideoItem? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isAwaitingFirstFrame: Boolean = false,
    val isFirstFrameRendered: Boolean = false,
    val isEnded: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1.0f,
    val aspectMode: VideoAspectMode = VideoAspectMode.FIT_VIDEO,
    val subtitlesEnabled: Boolean = true,
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    val sleepTimerRemainingMs: Long = 0L,
    val sleepAfterCurrentVideo: Boolean = false,
    val audioTracks: List<VideoPlayerTrackOption> = emptyList(),
    val subtitleTracks: List<VideoPlayerTrackOption> = emptyList(),
    val diagnostics: VideoTrackDiagnostics? = null,
    val errorType: VideoErrorType = VideoErrorType.NONE,
    val errorMessage: String? = null
)

/**
 * Dedicated lifecycle-bound Media3 ExoPlayer controller for local video playback.
 * Isolated from AuroraPlaybackService so music and video never share an ExoPlayer instance.
 */
@OptIn(UnstableApi::class)
class VideoPlayerController(
    private val context: Context,
    private val videoRepository: VideoRepository,
    private val mediaCoordinator: AuroraMediaCoordinator,
    private val gamingModeController: GamingModeController? = null
) {
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var player: ExoPlayer? = null
    private var pollJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var prepareWatchdogJob: Job? = null
    private var firstFrameWatchdogJob: Job? = null
    private var firstFrameWatchdogGeneration: Long = 0L
    private var playbackGeneration: Long = 0L
    private var currentPreparedUri: String? = null
    private var lastPeriodicPersistMs: Long = 0L

    private var sawTracksChangedForCurrentGen: Boolean = false
    private var sawVideoTrackInCurrentGen: Boolean = false
    private var sawSupportedVideoTrackInCurrentGen: Boolean = false
    private var sawAudioTrackInCurrentGen: Boolean = false
    private var expectFirstFrameWatchdogForCurrentGen: Boolean = true

    @VisibleForTesting
    internal var prepareTimeoutMs: Long = DEFAULT_PREPARE_TIMEOUT_MS

    @VisibleForTesting
    internal var firstFrameTimeoutMs: Long = DEFAULT_FIRST_FRAME_TIMEOUT_MS

    private var queue: List<VideoItem> = emptyList()
    private var currentIndex: Int = 0
    private var externalSubtitleUri: Uri? = null
    private var externalSubtitleConfig: MediaItem.SubtitleConfiguration? = null
    private var externalSubtitleLabel: String? = null

    var onQueuePlaybackUpdated: ((index: Int, activeUri: String, positionMs: Long) -> Unit)? = null

    private val _state = MutableStateFlow(VideoPlayerUiState())
    val state: StateFlow<VideoPlayerUiState> = _state.asStateFlow()

    val exoPlayer: ExoPlayer?
        get() = player

    fun currentQueueIndex(): Int = currentIndex

    fun currentExternalSubtitle(): Pair<Uri, String?>? =
        externalSubtitleUri?.let { it to externalSubtitleLabel }

    private data class PlaybackTag(
        val generation: Long,
        val uri: String
    )

    fun createPlayerIfNeeded(): ExoPlayer {
        player?.let { return it }

        // Bounded buffers tuned for 2 GB RAM devices (Samsung Galaxy A10) and active Gaming profile
        val isLowRam = DeviceTierHelper.inspect(context).recommendedUltraLight
        val activeProfile = gamingModeController?.config?.value?.profile ?: GamingProfile.OFF
        val tightBuffer = isLowRam || activeProfile != GamingProfile.OFF
        val minBufMs = if (activeProfile == GamingProfile.EXTREME) 5_000 else if (tightBuffer) 6_500 else 8_000
        val maxBufMs = if (activeProfile == GamingProfile.EXTREME) 12_000 else if (tightBuffer) 15_000 else 20_000
        val targetBytes = when {
            activeProfile == GamingProfile.EXTREME -> 6 * 1024 * 1024
            tightBuffer -> 10 * 1024 * 1024
            else -> 20 * 1024 * 1024
        }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(minBufMs, maxBufMs, 1_200, 2_500)
            .setTargetBufferBytes(targetBytes)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        val renderersFactory = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)

        val audioAttrs = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .setUsage(C.USAGE_MEDIA)
            .build()

        val created = ExoPlayer.Builder(context, renderersFactory)
            .setLoadControl(loadControl)
            .build()
            .apply {
                setAudioAttributes(audioAttrs, true)
                setHandleAudioBecomingNoisy(true)
                setWakeMode(C.WAKE_MODE_LOCAL)
                addAnalyticsListener(analyticsListener)
            }
        player = created
        return created
    }

    private fun resolvePlaybackTagFromEventTime(eventTime: AnalyticsListener.EventTime): PlaybackTag? {
        val timeline = eventTime.timeline
        val windowIndex = eventTime.windowIndex
        if (!timeline.isEmpty && windowIndex in 0 until timeline.windowCount) {
            val window = Timeline.Window()
            val mediaItem = timeline.getWindow(windowIndex, window).mediaItem
            val tag = mediaItem.localConfiguration?.tag as? PlaybackTag
            if (tag != null) {
                return tag
            }
            val mediaId = mediaItem.mediaId
            if (mediaId.isNotBlank()) {
                return PlaybackTag(generation = -1L, uri = mediaId)
            }
        }
        return null
    }

    private val analyticsListener = object : AnalyticsListener {
        override fun onIsPlayingChanged(
            eventTime: AnalyticsListener.EventTime,
            isPlaying: Boolean
        ) {
            val tag = resolvePlaybackTagFromEventTime(eventTime) ?: return
            handleIsPlayingChanged(
                isPlaying = isPlaying,
                expectedGeneration = tag.generation,
                expectedUri = tag.uri
            )
        }

        override fun onPlaybackStateChanged(
            eventTime: AnalyticsListener.EventTime,
            playbackState: Int
        ) {
            val tag = resolvePlaybackTagFromEventTime(eventTime) ?: return
            handlePlaybackStateChanged(
                playbackState = playbackState,
                expectedGeneration = tag.generation,
                expectedUri = tag.uri
            )
        }

        override fun onRenderedFirstFrame(
            eventTime: AnalyticsListener.EventTime,
            output: Any,
            renderTimeMs: Long
        ) {
            val tag = resolvePlaybackTagFromEventTime(eventTime) ?: return
            handleRenderedFirstFrame(
                expectedGeneration = tag.generation,
                expectedUri = tag.uri
            )
        }

        override fun onTracksChanged(
            eventTime: AnalyticsListener.EventTime,
            tracks: Tracks
        ) {
            val tag = resolvePlaybackTagFromEventTime(eventTime) ?: return
            handleTracksChanged(
                tracks = tracks,
                expectedGeneration = tag.generation,
                expectedUri = tag.uri
            )
        }

        override fun onPlayerError(
            eventTime: AnalyticsListener.EventTime,
            error: PlaybackException
        ) {
            val tag = resolvePlaybackTagFromEventTime(eventTime) ?: return
            handlePlayerError(
                error = error,
                expectedGeneration = tag.generation,
                expectedUri = tag.uri
            )
        }
    }

    private fun matchesCurrentPlayback(expectedGeneration: Long, expectedUri: String?): Boolean {
        if (expectedGeneration != playbackGeneration) return false
        val targetUri = currentPreparedUri ?: return false
        if (expectedUri != null && expectedUri != targetUri) return false
        return _state.value.video?.contentUri == targetUri
    }

    private fun isAudioOnlyMedia(cur: VideoPlayerUiState): Boolean {
        if (sawTracksChangedForCurrentGen) {
            return !sawVideoTrackInCurrentGen && sawAudioTrackInCurrentGen
        }
        val v = cur.video ?: return false
        return v.mimeType.startsWith("audio/", ignoreCase = true) && v.width == 0 && v.height == 0
    }

    private fun handleIsPlayingChanged(
        isPlaying: Boolean,
        expectedGeneration: Long,
        expectedUri: String?
    ) {
        if (!matchesCurrentPlayback(expectedGeneration, expectedUri)) return
        val active = player ?: return
        val pos = active.currentPosition.coerceAtLeast(0L)
        val dur = active.duration.coerceAtLeast(_state.value.video?.durationMs ?: 0L)
        val canClearError = isPlaying && active.playbackState != Player.STATE_IDLE &&
            (_state.value.errorMessage == null || _state.value.isFirstFrameRendered)
        _state.update {
            it.copy(
                isPlaying = isPlaying,
                positionMs = pos,
                durationMs = dur,
                errorType = if (canClearError) VideoErrorType.NONE else it.errorType,
                errorMessage = if (canClearError) null else it.errorMessage
            )
        }
        pushCoordinatorSummary()
        if (isPlaying) {
            restartPositionPoller()
        } else {
            pollJob?.cancel()
            pollJob = null
            if (_state.value.errorMessage == null) {
                persistProgressSnapshot(forceCompleted = false)
            }
        }
    }

    private fun handlePlaybackStateChanged(
        playbackState: Int,
        expectedGeneration: Long,
        expectedUri: String?
    ) {
        if (!matchesCurrentPlayback(expectedGeneration, expectedUri)) return
        val active = player ?: return
        val ended = playbackState == Player.STATE_ENDED
        val ready = playbackState == Player.STATE_READY
        val dur = active.duration.coerceAtLeast(_state.value.video?.durationMs ?: 0L)
        val cur = _state.value

        if (ready || ended) {
            prepareWatchdogJob?.cancel()
            prepareWatchdogJob = null
        }
        if (ended) {
            cancelAllWatchdogs()
            if (!cur.isFirstFrameRendered && !isAudioOnlyMedia(cur)) {
                pollJob?.cancel()
                pollJob = null
                active.pause()
                val (errType, errMsg) = if (sawTracksChangedForCurrentGen && sawVideoTrackInCurrentGen && !sawSupportedVideoTrackInCurrentGen) {
                    VideoErrorType.UNSUPPORTED_FORMAT to
                        "La pista de vídeo no es compatible o no se pudo decodificar en este dispositivo."
                } else if (dur <= 0L) {
                    VideoErrorType.PLAYBACK_ERROR to
                        "El vídeo está vacío, tiene duración cero o no contiene fotogramas válidos. Puedes reintentar o pasar al siguiente."
                } else {
                    VideoErrorType.PLAYBACK_ERROR to
                        "El vídeo finalizó sin mostrar ningún fotograma (archivo dañado o fallo de renderizado). Puedes reintentar o pasar al siguiente."
                }
                _state.update {
                    it.copy(
                        isPlaying = false,
                        isBuffering = false,
                        isAwaitingFirstFrame = false,
                        isEnded = false,
                        durationMs = dur,
                        errorType = if (it.errorMessage != null) it.errorType else errType,
                        errorMessage = it.errorMessage ?: errMsg
                    )
                }
                pushCoordinatorSummary()
                return
            }
        }

        val wasSleepEnd = ended && cur.sleepAfterCurrentVideo
        val awaitingFirstFrame = if (
            ended ||
            cur.isFirstFrameRendered ||
            cur.errorMessage != null ||
            !expectFirstFrameWatchdogForCurrentGen
        ) {
            false
        } else {
            cur.isAwaitingFirstFrame || ready || playbackState == Player.STATE_BUFFERING
        }

        _state.update {
            it.copy(
                isBuffering = playbackState == Player.STATE_BUFFERING && expectFirstFrameWatchdogForCurrentGen,
                isAwaitingFirstFrame = awaitingFirstFrame,
                isEnded = ended,
                durationMs = dur,
                sleepAfterCurrentVideo = if (wasSleepEnd) false else it.sleepAfterCurrentVideo
            )
        }

        val targetUri = currentPreparedUri ?: cur.video?.contentUri
        if (
            ready &&
            expectFirstFrameWatchdogForCurrentGen &&
            !cur.isFirstFrameRendered &&
            cur.errorMessage == null &&
            !targetUri.isNullOrBlank()
        ) {
            startFirstFrameWatchdog(expectedGeneration, targetUri)
        }

        if (ended) {
            persistProgressSnapshot(forceCompleted = true)
            if (wasSleepEnd) {
                active.pause()
                pushCoordinatorSummary()
            }
        }
    }

    private fun handleRenderedFirstFrame(expectedGeneration: Long, expectedUri: String?) {
        if (!matchesCurrentPlayback(expectedGeneration, expectedUri)) return
        cancelAllWatchdogs()
        _state.update {
            it.copy(
                isFirstFrameRendered = true,
                isAwaitingFirstFrame = false,
                isBuffering = false,
                errorType = VideoErrorType.NONE,
                errorMessage = null
            )
        }
    }

    private fun handleTracksChanged(
        tracks: Tracks,
        expectedGeneration: Long,
        expectedUri: String?
    ) {
        if (!matchesCurrentPlayback(expectedGeneration, expectedUri)) return
        updateTrackListsAndDiagnostics(tracks)
    }

    private fun handlePlayerError(
        error: PlaybackException,
        expectedGeneration: Long,
        expectedUri: String?
    ) {
        if (!matchesCurrentPlayback(expectedGeneration, expectedUri)) return
        cancelAllWatchdogs()
        pollJob?.cancel()
        pollJob = null
        val (type, message) = classifyPlaybackError(error)
        _state.update {
            it.copy(
                isPlaying = false,
                isBuffering = false,
                isAwaitingFirstFrame = false,
                errorType = type,
                errorMessage = message
            )
        }
        pushCoordinatorSummary()
    }

    fun startPlayback(
        videos: List<VideoItem>,
        startIndex: Int,
        startFromBeginning: Boolean,
        initialSpeed: Float,
        subtitlesEnabled: Boolean,
        overridePositionMs: Long? = null,
        preserveExternalSubtitle: Boolean = false
    ) {
        if (videos.isEmpty()) return
        queue = videos
        currentIndex = startIndex.coerceIn(0, videos.lastIndex)
        if (!preserveExternalSubtitle) {
            externalSubtitleUri = null
            externalSubtitleConfig = null
            externalSubtitleLabel = null
        }

        val target = queue[currentIndex]
        val resumeMs = when {
            overridePositionMs != null -> overridePositionMs.coerceAtLeast(0L)
            !startFromBeginning && target.hasMeaningfulResume -> target.lastPositionMs.coerceAtLeast(0L)
            else -> 0L
        }

        // Coordinate single-source playback: pauses Aurora Music immediately
        mediaCoordinator.onVideoPlaybackStarting(
            ActiveVideoSummary(
                contentUri = target.contentUri,
                title = target.title,
                durationMs = target.durationMs,
                positionMs = resumeMs,
                isPlaying = true
            )
        )

        val instance = createPlayerIfNeeded()
        val clampedSpeed = initialSpeed.coerceIn(0.5f, 2.0f)
        instance.playbackParameters = PlaybackParameters(clampedSpeed)
        instance.trackSelectionParameters = instance.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subtitlesEnabled)
            .build()

        val generation = ++playbackGeneration
        currentPreparedUri = target.contentUri
        sawTracksChangedForCurrentGen = false
        sawVideoTrackInCurrentGen = false
        sawSupportedVideoTrackInCurrentGen = false
        sawAudioTrackInCurrentGen = false
        expectFirstFrameWatchdogForCurrentGen = true
        cancelAllWatchdogs()

        _state.update {
            it.copy(
                video = target,
                isBuffering = true,
                isAwaitingFirstFrame = true,
                isFirstFrameRendered = false,
                positionMs = resumeMs,
                durationMs = target.durationMs,
                speed = clampedSpeed,
                subtitlesEnabled = subtitlesEnabled,
                hasPrevious = currentIndex > 0,
                hasNext = currentIndex < queue.lastIndex,
                isEnded = false,
                errorType = VideoErrorType.NONE,
                errorMessage = null
            )
        }

        onQueuePlaybackUpdated?.invoke(currentIndex, target.contentUri, resumeMs)

        val item = buildMediaItem(target, externalSubtitleConfig, generation)
        instance.setMediaItem(item, resumeMs)
        instance.prepare()
        instance.play()
        startPrepareWatchdog(generation, target.contentUri)
        restartPositionPoller()
    }

    fun retryCurrentPlayback(): Boolean {
        if (queue.isEmpty()) return false
        val resumePos = _state.value.positionMs.coerceAtLeast(0L)
        startPlayback(
            videos = queue,
            startIndex = currentIndex,
            startFromBeginning = false,
            initialSpeed = _state.value.speed,
            subtitlesEnabled = _state.value.subtitlesEnabled,
            overridePositionMs = resumePos,
            preserveExternalSubtitle = true
        )
        return true
    }

    fun enrichQueueMetadata(resolvedByUri: Map<String, VideoItem>) {
        if (queue.isEmpty() || resolvedByUri.isEmpty()) return
        var activeUpdated: VideoItem? = null
        val updatedQueue = queue.mapIndexed { idx, existing ->
            val rich = resolvedByUri[existing.contentUri] ?: return@mapIndexed existing
            val merged = existing.copy(
                id = if (rich.id != 0L) rich.id else existing.id,
                title = rich.title.ifBlank { existing.title },
                displayName = rich.displayName.ifBlank { existing.displayName },
                durationMs = if (existing.durationMs > 0L) existing.durationMs else rich.durationMs,
                sizeBytes = if (existing.sizeBytes > 0L) existing.sizeBytes else rich.sizeBytes,
                width = if (existing.width > 0) existing.width else rich.width,
                height = if (existing.height > 0) existing.height else rich.height,
                mimeType = existing.mimeType.ifBlank { rich.mimeType },
                folderPath = existing.folderPath.ifBlank { rich.folderPath },
                folderName = existing.folderName.ifBlank { rich.folderName },
                dateAddedSec = if (existing.dateAddedSec > 0L) existing.dateAddedSec else rich.dateAddedSec
            )
            if (idx == currentIndex) {
                activeUpdated = merged
            }
            merged
        }
        queue = updatedQueue
        val activeItem = activeUpdated
        if (activeItem != null) {
            _state.update { state ->
                val cur = state.video
                if (cur != null && cur.contentUri == activeItem.contentUri) {
                    state.copy(
                        video = activeItem,
                        durationMs = if (state.durationMs > 0L) state.durationMs else activeItem.durationMs
                    )
                } else {
                    state
                }
            }
        }
    }

    private fun cancelFirstFrameWatchdog() {
        firstFrameWatchdogJob?.cancel()
        firstFrameWatchdogJob = null
        firstFrameWatchdogGeneration = 0L
    }

    private fun cancelAllWatchdogs() {
        prepareWatchdogJob?.cancel()
        prepareWatchdogJob = null
        cancelFirstFrameWatchdog()
    }

    private fun startPrepareWatchdog(expectedGeneration: Long, expectedUri: String) {
        prepareWatchdogJob?.cancel()
        prepareWatchdogJob = uiScope.launch {
            delay(prepareTimeoutMs)
            if (playbackGeneration != expectedGeneration) return@launch
            val cur = _state.value
            val active = player
            val stillSameVideo = cur.video?.contentUri == expectedUri
            val stuckPreparing = !cur.isFirstFrameRendered &&
                cur.errorMessage == null &&
                (active == null || active.playbackState != Player.STATE_READY)
            if (stillSameVideo && stuckPreparing) {
                cancelAllWatchdogs()
                pollJob?.cancel()
                pollJob = null
                active?.pause()
                _state.update {
                    it.copy(
                        isPlaying = false,
                        isBuffering = false,
                        isAwaitingFirstFrame = false,
                        errorType = VideoErrorType.PLAYBACK_ERROR,
                        errorMessage = "El vídeo tardó demasiado en iniciar o el códec no respondió. Puedes reintentar o pasar al siguiente."
                    )
                }
                pushCoordinatorSummary()
            }
        }
    }

    private fun startFirstFrameWatchdog(expectedGeneration: Long, expectedUri: String) {
        if (firstFrameWatchdogGeneration == expectedGeneration && firstFrameWatchdogJob?.isActive == true) {
            return
        }
        cancelFirstFrameWatchdog()
        firstFrameWatchdogGeneration = expectedGeneration
        firstFrameWatchdogJob = uiScope.launch {
            delay(firstFrameTimeoutMs)
            if (playbackGeneration != expectedGeneration) return@launch
            val cur = _state.value
            val active = player
            val stillSameVideo = cur.video?.contentUri == expectedUri
            val stuckWithoutFrame = !cur.isFirstFrameRendered &&
                cur.errorMessage == null &&
                !cur.isEnded
            if (stillSameVideo && stuckWithoutFrame) {
                cancelAllWatchdogs()
                pollJob?.cancel()
                pollJob = null
                active?.pause()
                _state.update {
                    it.copy(
                        isPlaying = false,
                        isBuffering = false,
                        isAwaitingFirstFrame = false,
                        errorType = VideoErrorType.PLAYBACK_ERROR,
                        errorMessage = "El vídeo se preparó pero no mostró ningún fotograma (fallo de renderizado o códec). Puedes reintentar o pasar al siguiente."
                    )
                }
                pushCoordinatorSummary()
            }
        }
    }

    fun playNextInQueue(): Boolean {
        if (currentIndex >= queue.lastIndex) return false
        persistProgressSnapshot(forceCompleted = false)
        startPlayback(
            videos = queue,
            startIndex = currentIndex + 1,
            startFromBeginning = false,
            initialSpeed = _state.value.speed,
            subtitlesEnabled = _state.value.subtitlesEnabled
        )
        return true
    }

    fun playPreviousInQueue(): Boolean {
        val active = player
        if (active != null && active.currentPosition > 4_000L) {
            seekTo(0L)
            return true
        }
        if (currentIndex <= 0) {
            seekTo(0L)
            return false
        }
        persistProgressSnapshot(forceCompleted = false)
        startPlayback(
            videos = queue,
            startIndex = currentIndex - 1,
            startFromBeginning = false,
            initialSpeed = _state.value.speed,
            subtitlesEnabled = _state.value.subtitlesEnabled
        )
        return true
    }

    fun togglePlayPause() {
        val active = player ?: return
        if (active.isPlaying) {
            active.pause()
        } else {
            val currentVideo = _state.value.video
            if (currentVideo != null) {
                mediaCoordinator.onVideoPlaybackStarting(
                    ActiveVideoSummary(
                        contentUri = currentVideo.contentUri,
                        title = currentVideo.title,
                        durationMs = _state.value.durationMs,
                        positionMs = active.currentPosition.coerceAtLeast(0L),
                        isPlaying = true
                    )
                )
            }
            if (active.playbackState == Player.STATE_ENDED) {
                seekTo(0L)
            }
            if (active.playbackState == Player.STATE_IDLE) {
                active.prepare()
            }
            if (!_state.value.isFirstFrameRendered && active.playbackState != Player.STATE_ENDED) {
                expectFirstFrameWatchdogForCurrentGen = true
                _state.update { it.copy(isAwaitingFirstFrame = true) }
                val targetUri = currentPreparedUri ?: _state.value.video?.contentUri
                if (active.playbackState == Player.STATE_READY && !targetUri.isNullOrBlank()) {
                    startFirstFrameWatchdog(playbackGeneration, targetUri)
                }
            }
            active.play()
        }
    }

    fun pause() {
        player?.let { active ->
            if (active.isPlaying || active.playWhenReady) {
                active.pause()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val active = player ?: return
        val maxDur = active.duration.takeIf { it > 0L } ?: _state.value.durationMs
        val clamped = if (maxDur > 0L) positionMs.coerceIn(0L, maxDur) else positionMs.coerceAtLeast(0L)
        active.seekTo(clamped)
        _state.update { it.copy(positionMs = clamped, isEnded = false) }
        pushCoordinatorSummary()
    }

    fun skipBy(deltaMs: Long) {
        val active = player ?: return
        val current = active.currentPosition.coerceAtLeast(0L)
        seekTo(current + deltaMs)
    }

    fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        player?.playbackParameters = PlaybackParameters(clamped)
        _state.update { it.copy(speed = clamped) }
    }

    fun cycleAspectMode(): VideoAspectMode {
        val entries = VideoAspectMode.entries
        val next = entries[(_state.value.aspectMode.ordinal + 1) % entries.size]
        _state.update { it.copy(aspectMode = next) }
        return next
    }

    fun setAspectMode(mode: VideoAspectMode) {
        _state.update { it.copy(aspectMode = mode) }
    }

    fun startSleepTimer(minutes: Int) {
        val clampedMin = minutes.coerceAtLeast(1)
        sleepTimerJob?.cancel()
        val durationMs = clampedMin * 60_000L
        _state.update {
            it.copy(
                sleepTimerRemainingMs = durationMs,
                sleepAfterCurrentVideo = false
            )
        }
        sleepTimerJob = uiScope.launch {
            var remaining = durationMs
            while (remaining > 0L) {
                delay(1_000L)
                remaining = (remaining - 1_000L).coerceAtLeast(0L)
                _state.update { it.copy(sleepTimerRemainingMs = remaining) }
            }
            pause()
            pushCoordinatorSummary()
        }
    }

    fun toggleSleepAfterCurrentVideo() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        val next = !_state.value.sleepAfterCurrentVideo
        _state.update {
            it.copy(
                sleepTimerRemainingMs = 0L,
                sleepAfterCurrentVideo = next
            )
        }
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        _state.update {
            it.copy(
                sleepTimerRemainingMs = 0L,
                sleepAfterCurrentVideo = false
            )
        }
    }

    fun selectAudioTrack(option: VideoPlayerTrackOption) {
        val active = player ?: return
        active.trackSelectionParameters = active.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .addOverride(TrackSelectionOverride(option.mediaTrackGroup, listOf(option.trackIndex)))
            .build()
    }

    fun setSubtitlesEnabled(enabled: Boolean) {
        val active = player ?: return
        active.trackSelectionParameters = active.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enabled)
            .build()
        _state.update { it.copy(subtitlesEnabled = enabled) }
    }

    fun selectSubtitleTrack(option: VideoPlayerTrackOption) {
        val active = player ?: return
        active.trackSelectionParameters = active.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .addOverride(TrackSelectionOverride(option.mediaTrackGroup, listOf(option.trackIndex)))
            .build()
        _state.update { it.copy(subtitlesEnabled = true) }
    }

    fun attachExternalSubtitle(uri: Uri, displayName: String?) {
        val active = player ?: return
        val currentVideo = _state.value.video ?: return
        val lower = (displayName ?: uri.lastPathSegment ?: "").lowercase(Locale.ROOT)
        val mime = when {
            lower.endsWith(".vtt") -> MimeTypes.TEXT_VTT
            lower.endsWith(".ssa") || lower.endsWith(".ass") -> MimeTypes.TEXT_SSA
            else -> MimeTypes.APPLICATION_SUBRIP
        }
        val cleanName = displayName?.takeIf { it.isNotBlank() } ?: "Subtítulo externo"
        val subConfig = MediaItem.SubtitleConfiguration.Builder(uri)
            .setMimeType(mime)
            .setLanguage("es")
            .setLabel(cleanName)
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .build()
        externalSubtitleUri = uri
        externalSubtitleConfig = subConfig
        externalSubtitleLabel = cleanName

        val wasEnded = active.playbackState == Player.STATE_ENDED || _state.value.isEnded
        val hasActivePlayIntent = !wasEnded && (
            active.isPlaying ||
                (active.playWhenReady &&
                    _state.value.errorMessage == null &&
                    active.playbackState != Player.STATE_IDLE)
            )
        val generation = ++playbackGeneration
        currentPreparedUri = currentVideo.contentUri
        sawTracksChangedForCurrentGen = false
        sawVideoTrackInCurrentGen = false
        sawSupportedVideoTrackInCurrentGen = false
        sawAudioTrackInCurrentGen = false
        expectFirstFrameWatchdogForCurrentGen = hasActivePlayIntent
        cancelAllWatchdogs()
        val currentPos = active.currentPosition
            .coerceAtLeast(_state.value.positionMs)
            .coerceAtLeast(0L)
        active.trackSelectionParameters = active.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .build()
        _state.update {
            it.copy(
                subtitlesEnabled = true,
                isPlaying = active.isPlaying && !wasEnded,
                isBuffering = hasActivePlayIntent,
                isAwaitingFirstFrame = hasActivePlayIntent,
                isFirstFrameRendered = if (hasActivePlayIntent) false else it.isFirstFrameRendered,
                isEnded = wasEnded,
                diagnostics = (it.diagnostics ?: VideoTrackDiagnostics()).copy(
                    externalSubtitleName = cleanName
                ),
                errorType = VideoErrorType.NONE,
                errorMessage = null
            )
        }
        active.setMediaItem(buildMediaItem(currentVideo, subConfig, generation), currentPos)
        active.prepare()
        if (hasActivePlayIntent) {
            active.play()
            startPrepareWatchdog(generation, currentVideo.contentUri)
        } else {
            active.pause()
        }
    }

    fun updateFavoriteFlag(isFavorite: Boolean) {
        _state.update { current ->
            current.copy(video = current.video?.copy(isFavorite = isFavorite))
        }
    }

    fun applyPersistedHistory(
        targetUri: String,
        positionMs: Long,
        durationMs: Long,
        isFavorite: Boolean,
        isCompleted: Boolean,
        allowResumeSeek: Boolean
    ) {
        val cur = _state.value.video ?: return
        if (cur.contentUri != targetUri) return
        val hasMeaningful = positionMs > 2_000L && !isCompleted && (durationMs <= 0L || positionMs < durationMs - 2_500L)
        _state.update { state ->
            state.copy(
                video = state.video?.copy(
                    lastPositionMs = positionMs,
                    isFavorite = isFavorite,
                    isCompleted = isCompleted
                )
            )
        }
        val activePos = player?.currentPosition?.coerceAtLeast(0L) ?: _state.value.positionMs
        if (allowResumeSeek && hasMeaningful && activePos < 1_500L) {
            seekTo(positionMs)
        }
    }

    private fun createCurrentAnalyticsEventTimeForTest(): AnalyticsListener.EventTime {
        val active = player
        val curTimeline = active?.currentTimeline?.takeIf { !it.isEmpty }
            ?: run {
                val curVideo = _state.value.video ?: VideoItem(
                    id = 0L,
                    contentUri = currentPreparedUri ?: "",
                    title = "",
                    displayName = "",
                    durationMs = 0L,
                    sizeBytes = 0L
                )
                SinglePeriodTimeline(
                    C.TIME_UNSET,
                    true,
                    false,
                    false,
                    null,
                    buildMediaItem(curVideo, externalSubtitleConfig, playbackGeneration)
                )
            }
        val wIdx = (active?.currentMediaItemIndex ?: 0).coerceIn(0, (curTimeline.windowCount - 1).coerceAtLeast(0))
        val curPos = active?.currentPosition?.coerceAtLeast(0L) ?: _state.value.positionMs
        return AnalyticsListener.EventTime(
            0L,
            curTimeline,
            wIdx,
            null,
            curPos,
            curTimeline,
            wIdx,
            null,
            curPos,
            0L
        )
    }

    @VisibleForTesting
    internal fun createEventTimeForVideoGenerationForTest(
        video: VideoItem,
        generation: Long
    ): AnalyticsListener.EventTime {
        val item = buildMediaItem(video, null, generation)
        val eventTimeline = SinglePeriodTimeline(C.TIME_UNSET, true, false, false, null, item)
        val activeTimeline = player?.currentTimeline ?: Timeline.EMPTY
        val activeWindowIdx = player?.currentMediaItemIndex ?: 0
        return AnalyticsListener.EventTime(
            0L,
            eventTimeline,
            0,
            null,
            0L,
            activeTimeline,
            activeWindowIdx,
            null,
            0L,
            0L
        )
    }

    @VisibleForTesting
    internal fun dispatchAnalyticsPlaybackStateForTest(
        eventTime: AnalyticsListener.EventTime,
        playbackState: Int
    ) {
        analyticsListener.onPlaybackStateChanged(eventTime, playbackState)
    }

    @VisibleForTesting
    internal fun dispatchAnalyticsIsPlayingForTest(
        eventTime: AnalyticsListener.EventTime,
        isPlaying: Boolean
    ) {
        analyticsListener.onIsPlayingChanged(eventTime, isPlaying)
    }

    @VisibleForTesting
    internal fun dispatchAnalyticsRenderedFirstFrameForTest(eventTime: AnalyticsListener.EventTime) {
        analyticsListener.onRenderedFirstFrame(eventTime, Any(), 0L)
    }

    @VisibleForTesting
    internal fun dispatchAnalyticsPlayerErrorForTest(
        eventTime: AnalyticsListener.EventTime,
        error: PlaybackException
    ) {
        analyticsListener.onPlayerError(eventTime, error)
    }

    @VisibleForTesting
    internal fun dispatchAnalyticsTracksChangedForTest(
        eventTime: AnalyticsListener.EventTime,
        tracks: Tracks
    ) {
        analyticsListener.onTracksChanged(eventTime, tracks)
    }

    @VisibleForTesting
    internal fun simulatePlayerErrorForTest(error: PlaybackException) {
        analyticsListener.onPlayerError(createCurrentAnalyticsEventTimeForTest(), error)
    }

    @VisibleForTesting
    internal fun simulatePlayerErrorForGenerationForTest(
        error: PlaybackException,
        generation: Long,
        uri: String?
    ) {
        val targetVideo = VideoItem(
            id = 0L,
            contentUri = uri.orEmpty(),
            title = "",
            displayName = "",
            durationMs = 0L,
            sizeBytes = 0L
        )
        analyticsListener.onPlayerError(createEventTimeForVideoGenerationForTest(targetVideo, generation), error)
    }

    @VisibleForTesting
    internal fun simulatePlaybackStateForTest(playbackState: Int) {
        analyticsListener.onPlaybackStateChanged(createCurrentAnalyticsEventTimeForTest(), playbackState)
    }

    @VisibleForTesting
    internal fun simulatePlaybackStateForGenerationForTest(
        playbackState: Int,
        generation: Long,
        uri: String?
    ) {
        val targetVideo = VideoItem(
            id = 0L,
            contentUri = uri.orEmpty(),
            title = "",
            displayName = "",
            durationMs = 0L,
            sizeBytes = 0L
        )
        analyticsListener.onPlaybackStateChanged(createEventTimeForVideoGenerationForTest(targetVideo, generation), playbackState)
    }

    @VisibleForTesting
    internal fun simulateRenderedFirstFrameForTest() {
        analyticsListener.onRenderedFirstFrame(createCurrentAnalyticsEventTimeForTest(), Any(), 0L)
    }

    @VisibleForTesting
    internal fun simulateRenderedFirstFrameForGenerationForTest(generation: Long, uri: String?) {
        val targetVideo = VideoItem(
            id = 0L,
            contentUri = uri.orEmpty(),
            title = "",
            displayName = "",
            durationMs = 0L,
            sizeBytes = 0L
        )
        analyticsListener.onRenderedFirstFrame(createEventTimeForVideoGenerationForTest(targetVideo, generation), Any(), 0L)
    }

    @VisibleForTesting
    internal fun simulateTracksClassificationForTest(
        hasVideoTrack: Boolean,
        hasSupportedVideoTrack: Boolean,
        hasAudioTrack: Boolean,
        generation: Long = playbackGeneration,
        uri: String? = currentPreparedUri
    ) {
        if (!matchesCurrentPlayback(generation, uri)) return
        applyTrackClassification(hasVideoTrack, hasSupportedVideoTrack, hasAudioTrack)
    }

    @VisibleForTesting
    internal fun currentPlaybackGenerationForTest(): Long = playbackGeneration

    @VisibleForTesting
    internal fun currentExternalSubtitleLabelForTest(): String? = externalSubtitleLabel

    @VisibleForTesting
    internal fun hasExternalSubtitleConfigForTest(): Boolean = externalSubtitleConfig != null

    @VisibleForTesting
    internal fun isFirstFrameWatchdogActiveForTest(): Boolean = firstFrameWatchdogJob?.isActive == true

    @VisibleForTesting
    internal fun isPrepareWatchdogActiveForTest(): Boolean = prepareWatchdogJob?.isActive == true

    fun syncCurrentProgressToRepository() {
        persistProgressSnapshot(forceCompleted = false)
    }

    fun release() {
        playbackGeneration++
        currentPreparedUri = null
        cancelAllWatchdogs()
        pollJob?.cancel()
        pollJob = null
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        persistProgressSnapshot(forceCompleted = false)
        player?.let { active ->
            runCatching {
                active.removeAnalyticsListener(analyticsListener)
                active.stop()
                active.clearVideoSurface()
                active.release()
            }
        }
        player = null
        mediaCoordinator.onVideoPlaybackReleased()
        uiScope.cancel()
    }

    private fun restartPositionPoller() {
        pollJob?.cancel()
        val active = player ?: return
        if (!active.isPlaying) return
        pollJob = uiScope.launch {
            while (true) {
                val interval = gamingModeController?.config?.value?.uiPollIntervalMs ?: 400L
                val pos = active.currentPosition.coerceAtLeast(0L)
                val dur = active.duration.coerceAtLeast(_state.value.video?.durationMs ?: 0L)
                val cur = _state.value
                if (cur.positionMs != pos || cur.durationMs != dur) {
                    _state.update { it.copy(positionMs = pos, durationMs = dur) }
                    pushCoordinatorSummary()
                }

                val now = System.currentTimeMillis()
                if (now - lastPeriodicPersistMs >= 5_000L) {
                    lastPeriodicPersistMs = now
                    persistProgressSnapshot(forceCompleted = false)
                }
                delay(interval)
            }
        }
    }

    private fun pushCoordinatorSummary() {
        val video = _state.value.video ?: return
        val active = player
        mediaCoordinator.updateActiveVideoSummary(
            ActiveVideoSummary(
                contentUri = video.contentUri,
                title = video.title,
                durationMs = _state.value.durationMs,
                positionMs = active?.currentPosition?.coerceAtLeast(0L) ?: _state.value.positionMs,
                isPlaying = active?.isPlaying ?: _state.value.isPlaying
            )
        )
    }

    private fun persistProgressSnapshot(forceCompleted: Boolean) {
        val video = _state.value.video ?: return
        val active = player
        val pos = active?.currentPosition?.coerceAtLeast(0L) ?: _state.value.positionMs
        val dur = (active?.duration ?: 0L).coerceAtLeast(video.durationMs)
        val remaining = dur - pos
        val completed = forceCompleted || (dur > 0L && remaining <= 2_500L && pos > dur / 2)
        persistScope.launch {
            videoRepository.saveVideoProgress(
                videoUri = video.contentUri,
                title = video.title,
                positionMs = pos,
                durationMs = dur,
                isCompleted = completed
            )
        }
    }

    private fun resolveTrackLabel(
        rawLabel: String?,
        rawLang: String?,
        fallbackPrefix: String,
        index: Int
    ): String {
        val cleanLabel = rawLabel?.takeIf { it.isNotBlank() }
        if (cleanLabel != null) return cleanLabel
        val code = rawLang?.trim()?.lowercase(Locale.ROOT)
        if (!code.isNullOrBlank() && code != "und" && code != "unknown") {
            val display = Locale.forLanguageTag(code).displayLanguage
            if (display.isNotBlank() && !display.equals(code, ignoreCase = true) && display != "und") {
                return display.replaceFirstChar { it.titlecase(Locale.getDefault()) }
            }
        }
        return "$fallbackPrefix $index"
    }

    private fun updateTrackListsAndDiagnostics(tracks: Tracks) {
        val audioList = ArrayList<VideoPlayerTrackOption>()
        val subtitleList = ArrayList<VideoPlayerTrackOption>()

        var videoW = _state.value.video?.width ?: 0
        var videoH = _state.value.video?.height ?: 0
        var videoMime = _state.value.video?.mimeType ?: ""
        var fps = 0f
        var vBitrate = 0
        var audioMime = ""
        var audioChannels = 0
        var audioSampleRate = 0

        var hasAnyVideoTrack = false
        var hasSupportedVideoTrack = false
        var hasAnyAudioTrack = false

        for (group in tracks.groups) {
            when (group.type) {
                C.TRACK_TYPE_VIDEO -> {
                    hasAnyVideoTrack = true
                    for (i in 0 until group.length) {
                        val fmt = group.getTrackFormat(i)
                        if (group.isTrackSupported(i) || group.isTrackSelected(i)) {
                            hasSupportedVideoTrack = true
                        }
                        if (group.isTrackSelected(i) || videoW == 0) {
                            if (fmt.width > 0) videoW = fmt.width
                            if (fmt.height > 0) videoH = fmt.height
                            fmt.sampleMimeType?.takeIf { it.isNotBlank() }?.let { videoMime = it }
                            if (fmt.frameRate > 0f) fps = fmt.frameRate
                            if (fmt.bitrate > 0) vBitrate = fmt.bitrate
                        }
                    }
                }
                C.TRACK_TYPE_AUDIO -> {
                    hasAnyAudioTrack = true
                    for (i in 0 until group.length) {
                        val fmt = group.getTrackFormat(i)
                        val selected = group.isTrackSelected(i)
                        if (selected || audioMime.isBlank()) {
                            fmt.sampleMimeType?.takeIf { it.isNotBlank() }?.let { audioMime = it }
                            if (fmt.channelCount > 0) audioChannels = fmt.channelCount
                            if (fmt.sampleRate > 0) audioSampleRate = fmt.sampleRate
                        }
                        val label = resolveTrackLabel(fmt.label, fmt.language, "Pista de audio", audioList.size + 1)
                        val detailParts = buildList {
                            if (fmt.channelCount > 0) add("${fmt.channelCount} ch")
                            if (fmt.sampleRate > 0) add("${fmt.sampleRate / 1000} kHz")
                            fmt.sampleMimeType?.substringAfter('/')?.uppercase(Locale.ROOT)?.let { add(it) }
                        }
                        audioList.add(
                            VideoPlayerTrackOption(
                                id = "a_${audioList.size}_$i",
                                mediaTrackGroup = group.mediaTrackGroup,
                                trackIndex = i,
                                label = label,
                                detail = detailParts.joinToString(" · "),
                                isSelected = selected
                            )
                        )
                    }
                }
                C.TRACK_TYPE_TEXT -> {
                    for (i in 0 until group.length) {
                        val fmt = group.getTrackFormat(i)
                        val label = resolveTrackLabel(fmt.label, fmt.language, "Subtítulo", subtitleList.size + 1)
                        val detail = fmt.sampleMimeType?.substringAfter('/')?.uppercase(Locale.ROOT) ?: "SUB"
                        subtitleList.add(
                            VideoPlayerTrackOption(
                                id = "t_${subtitleList.size}_$i",
                                mediaTrackGroup = group.mediaTrackGroup,
                                trackIndex = i,
                                label = label,
                                detail = detail,
                                isSelected = group.isTrackSelected(i)
                            )
                        )
                    }
                }
            }
        }

        _state.update {
            it.copy(
                audioTracks = audioList,
                subtitleTracks = subtitleList,
                diagnostics = VideoTrackDiagnostics(
                    videoWidth = videoW,
                    videoHeight = videoH,
                    videoMime = videoMime,
                    frameRate = fps,
                    videoBitrate = vBitrate,
                    audioMime = audioMime,
                    audioChannels = audioChannels,
                    audioSampleRate = audioSampleRate,
                    externalSubtitleName = externalSubtitleLabel
                )
            )
        }
        applyTrackClassification(hasAnyVideoTrack, hasSupportedVideoTrack, hasAnyAudioTrack)
    }

    private fun applyTrackClassification(
        hasVideoTrack: Boolean,
        hasSupportedVideoTrack: Boolean,
        hasAudioTrack: Boolean
    ) {
        sawTracksChangedForCurrentGen = true
        sawVideoTrackInCurrentGen = hasVideoTrack
        sawSupportedVideoTrackInCurrentGen = hasSupportedVideoTrack
        sawAudioTrackInCurrentGen = hasAudioTrack

        val cur = _state.value
        if (hasVideoTrack && !hasSupportedVideoTrack && !cur.isFirstFrameRendered && cur.errorMessage == null) {
            cancelAllWatchdogs()
            pollJob?.cancel()
            pollJob = null
            player?.pause()
            _state.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    isAwaitingFirstFrame = false,
                    isEnded = false,
                    errorType = VideoErrorType.UNSUPPORTED_FORMAT,
                    errorMessage = "La pista de vídeo no es compatible o no se pudo decodificar en este dispositivo."
                )
            }
            pushCoordinatorSummary()
        }
    }

    private fun buildMediaItem(
        video: VideoItem,
        subConfig: MediaItem.SubtitleConfiguration?,
        generation: Long
    ): MediaItem {
        val builder = MediaItem.Builder()
            .setMediaId(video.contentUri)
            .setUri(video.contentUri.toUri())
            .setTag(PlaybackTag(generation, video.contentUri))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(video.title)
                    .build()
            )
        if (subConfig != null) {
            builder.setSubtitleConfigurations(listOf(subConfig))
        }
        return builder.build()
    }

    companion object {
        const val DEFAULT_PREPARE_TIMEOUT_MS = 10_000L
        const val DEFAULT_FIRST_FRAME_TIMEOUT_MS = 6_000L

        @VisibleForTesting
        internal fun classifyPlaybackError(error: PlaybackException): Pair<VideoErrorType, String> {
            var cause: Throwable? = error
            var hasFileNotFound = false
            var hasSecurity = false
            while (cause != null) {
                when (cause) {
                    is FileNotFoundException -> hasFileNotFound = true
                    is SecurityException -> hasSecurity = true
                }
                cause = cause.cause
            }

            return when {
                hasSecurity || error.errorCode == PlaybackException.ERROR_CODE_IO_NO_PERMISSION ->
                    VideoErrorType.PERMISSION_REVOKED to
                        "Permiso revocado o bloqueado para leer este vídeo. Concede acceso nuevamente."
                hasFileNotFound || error.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
                    VideoErrorType.FILE_MISSING to
                        "Archivo no encontrado. Es posible que el vídeo haya sido movido o eliminado."
                error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ->
                    VideoErrorType.UNSUPPORTED_FORMAT to
                        "Formato o códec no compatible con este dispositivo (${error.errorCodeName})."
                else ->
                    VideoErrorType.PLAYBACK_ERROR to
                        "No se pudo reproducir este vídeo (${error.errorCodeName})."
            }
        }
    }
}
