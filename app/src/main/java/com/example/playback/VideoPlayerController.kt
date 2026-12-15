package com.example.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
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
import java.util.Locale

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
    val isEnded: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1.0f,
    val aspectMode: VideoAspectMode = VideoAspectMode.FIT_VIDEO,
    val subtitlesEnabled: Boolean = true,
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    val audioTracks: List<VideoPlayerTrackOption> = emptyList(),
    val subtitleTracks: List<VideoPlayerTrackOption> = emptyList(),
    val diagnostics: VideoTrackDiagnostics? = null,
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
    private var lastPeriodicPersistMs: Long = 0L

    private var queue: List<VideoItem> = emptyList()
    private var currentIndex: Int = 0
    private var externalSubtitleConfig: MediaItem.SubtitleConfiguration? = null
    private var externalSubtitleLabel: String? = null

    private val _state = MutableStateFlow(VideoPlayerUiState())
    val state: StateFlow<VideoPlayerUiState> = _state.asStateFlow()

    val exoPlayer: ExoPlayer?
        get() = player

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
                addListener(playerListener)
            }
        player = created
        return created
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val active = player ?: return
            val pos = active.currentPosition.coerceAtLeast(0L)
            val dur = active.duration.coerceAtLeast(_state.value.video?.durationMs ?: 0L)
            _state.update {
                it.copy(
                    isPlaying = isPlaying,
                    positionMs = pos,
                    durationMs = dur,
                    errorMessage = null
                )
            }
            pushCoordinatorSummary()
            if (isPlaying) {
                restartPositionPoller()
            } else {
                pollJob?.cancel()
                pollJob = null
                persistProgressSnapshot(forceCompleted = false)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val active = player ?: return
            val ended = playbackState == Player.STATE_ENDED
            val dur = active.duration.coerceAtLeast(_state.value.video?.durationMs ?: 0L)
            _state.update {
                it.copy(
                    isBuffering = playbackState == Player.STATE_BUFFERING,
                    isEnded = ended,
                    durationMs = dur
                )
            }
            if (ended) {
                persistProgressSnapshot(forceCompleted = true)
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            updateTrackListsAndDiagnostics(tracks)
        }

        override fun onPlayerError(error: PlaybackException) {
            pollJob?.cancel()
            _state.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    errorMessage = "No se pudo reproducir este vídeo (${error.errorCodeName})."
                )
            }
        }
    }

    fun startPlayback(
        videos: List<VideoItem>,
        startIndex: Int,
        startFromBeginning: Boolean,
        initialSpeed: Float,
        subtitlesEnabled: Boolean
    ) {
        if (videos.isEmpty()) return
        queue = videos
        currentIndex = startIndex.coerceIn(0, videos.lastIndex)
        externalSubtitleConfig = null
        externalSubtitleLabel = null

        val target = queue[currentIndex]
        val resumeMs = if (!startFromBeginning && target.hasMeaningfulResume) {
            target.lastPositionMs.coerceAtLeast(0L)
        } else {
            0L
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

        _state.update {
            it.copy(
                video = target,
                positionMs = resumeMs,
                durationMs = target.durationMs,
                speed = clampedSpeed,
                subtitlesEnabled = subtitlesEnabled,
                hasPrevious = currentIndex > 0,
                hasNext = currentIndex < queue.lastIndex,
                isEnded = false,
                errorMessage = null
            )
        }

        val item = buildMediaItem(target, null)
        instance.setMediaItem(item, resumeMs)
        instance.prepare()
        instance.play()
        restartPositionPoller()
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
                active.seekTo(0L)
            }
            if (active.playbackState == Player.STATE_IDLE) {
                active.prepare()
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
        externalSubtitleConfig = subConfig
        externalSubtitleLabel = cleanName

        val currentPos = active.currentPosition.coerceAtLeast(0L)
        val wasPlaying = active.isPlaying
        active.trackSelectionParameters = active.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()
        active.setMediaItem(buildMediaItem(currentVideo, subConfig), currentPos)
        active.prepare()
        if (wasPlaying) active.play()
        _state.update { it.copy(subtitlesEnabled = true) }
    }

    fun updateFavoriteFlag(isFavorite: Boolean) {
        _state.update { current ->
            current.copy(video = current.video?.copy(isFavorite = isFavorite))
        }
    }

    fun syncCurrentProgressToRepository() {
        persistProgressSnapshot(forceCompleted = false)
    }

    fun release() {
        pollJob?.cancel()
        pollJob = null
        persistProgressSnapshot(forceCompleted = false)
        player?.let { active ->
            runCatching {
                active.removeListener(playerListener)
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
        val completed = forceCompleted || (dur > 0L && pos >= dur - 3_000L)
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

        for (group in tracks.groups) {
            when (group.type) {
                C.TRACK_TYPE_VIDEO -> {
                    for (i in 0 until group.length) {
                        val fmt = group.getTrackFormat(i)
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
                    for (i in 0 until group.length) {
                        val fmt = group.getTrackFormat(i)
                        val selected = group.isTrackSelected(i)
                        if (selected || audioMime.isBlank()) {
                            fmt.sampleMimeType?.takeIf { it.isNotBlank() }?.let { audioMime = it }
                            if (fmt.channelCount > 0) audioChannels = fmt.channelCount
                            if (fmt.sampleRate > 0) audioSampleRate = fmt.sampleRate
                        }
                        val langLabel = fmt.language?.let { code ->
                            Locale.forLanguageTag(code).displayLanguage.takeIf { it.isNotBlank() }
                        }
                        val label = fmt.label?.takeIf { it.isNotBlank() }
                            ?: langLabel
                            ?: "Pista de audio ${audioList.size + 1}"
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
                        val langLabel = fmt.language?.let { code ->
                            Locale.forLanguageTag(code).displayLanguage.takeIf { it.isNotBlank() }
                        }
                        val label = fmt.label?.takeIf { it.isNotBlank() }
                            ?: langLabel
                            ?: "Subtítulo ${subtitleList.size + 1}"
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
    }

    private fun buildMediaItem(
        video: VideoItem,
        subConfig: MediaItem.SubtitleConfiguration?
    ): MediaItem {
        val builder = MediaItem.Builder()
            .setMediaId(video.contentUri)
            .setUri(Uri.parse(video.contentUri))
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
}
