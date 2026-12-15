package com.example.ui.video

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Rational
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.PopupMenu
import android.widget.SeekBar
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.SubtitleView
import com.example.AuroraApplication
import com.example.R
import com.example.core.FormatUtils
import com.example.databinding.ActivityVideoPlayerBinding
import com.example.domain.model.VideoAspectMode
import com.example.domain.model.VideoItem
import com.example.domain.model.VideoOrientationMode
import com.example.playback.VideoPlayerController
import com.example.playback.VideoPlayerUiState
import com.example.ui.common.AuroraThemeColors
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.GlassDialog
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
class VideoPlayerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVideoPlayerBinding
    private lateinit var app: AuroraApplication
    private lateinit var videoController: VideoPlayerController
    private lateinit var audioManager: AudioManager

    private var hudVisible: Boolean = true
    private var isTouchLocked: Boolean = false
    private var isScrubbingSeekbar: Boolean = false
    private var seekSecondsSetting: Int = 10
    private var gesturesEnabledSetting: Boolean = true
    private var pipEnabledSetting: Boolean = true
    private var pipReceiverRegistered: Boolean = false
    private var isManualLandscape: Boolean = false

    private var autoHideJob: Job? = null
    private var unlockPillJob: Job? = null
    private var feedbackJob: Job? = null
    private var launchIntentJob: Job? = null
    private var lastVideoHeaderKey: String? = null
    private var lastPipParamsKey: String? = null
    private var lastAppliedAspectMode: VideoAspectMode? = null

    private var restoredVideoUri: String? = null
    private var restoredPositionMs: Long = -1L
    private var restoredSpeed: Float? = null
    private var restoredSubtitlesEnabled: Boolean? = null
    private var restoredAspectOrdinal: Int = -1
    private var restoredTouchLocked: Boolean = false
    private var restoredManualLandscape: Boolean? = null

    private val subtitlePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val displayName = resolveUriDisplayName(uri)
            videoController.attachExternalSubtitle(uri, displayName)
            Snackbar.make(binding.root, "Subtítulo cargado: ${displayName ?: "archivo"}", Snackbar.LENGTH_SHORT).show()
        }
    }

    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_PIP_TOGGLE_PLAY) {
                videoController.togglePlayPause()
                updatePipParamsIfSupported()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_AuroraMusic)
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityVideoPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        app = application as AuroraApplication
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        videoController = VideoPlayerController(
            context = this,
            videoRepository = app.videoRepository,
            mediaCoordinator = app.mediaCoordinator,
            gamingModeController = app.gamingModeController
        )

        if (savedInstanceState != null) {
            restoredVideoUri = savedInstanceState.getString(KEY_STATE_VIDEO_URI)
            restoredPositionMs = savedInstanceState.getLong(KEY_STATE_POSITION_MS, -1L)
            if (savedInstanceState.containsKey(KEY_STATE_SPEED)) {
                restoredSpeed = savedInstanceState.getFloat(KEY_STATE_SPEED, 1.0f)
            }
            if (savedInstanceState.containsKey(KEY_STATE_SUBTITLES_ENABLED)) {
                restoredSubtitlesEnabled = savedInstanceState.getBoolean(KEY_STATE_SUBTITLES_ENABLED, true)
            }
            restoredAspectOrdinal = savedInstanceState.getInt(KEY_STATE_ASPECT_ORDINAL, -1)
            restoredTouchLocked = savedInstanceState.getBoolean(KEY_STATE_TOUCH_LOCKED, false)
            if (savedInstanceState.containsKey(KEY_STATE_MANUAL_LANDSCAPE)) {
                restoredManualLandscape = savedInstanceState.getBoolean(KEY_STATE_MANUAL_LANDSCAPE)
            }
        }

        setupSystemBarsAndInsets()
        setupPlayerViewAndControls()
        setupTouchGestures()
        observePlayerState()
        if (restoredAspectOrdinal in VideoAspectMode.entries.indices) {
            val mode = VideoAspectMode.entries[restoredAspectOrdinal]
            videoController.setAspectMode(mode)
            applyAspectMode(mode)
            lastAppliedAspectMode = mode
        }
        if (restoredTouchLocked) {
            setTouchLocked(true)
        }
        launchFromIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::videoController.isInitialized) return
        val curState = videoController.state.value
        val activeUri = curState.video?.contentUri ?: intent?.getStringExtra(EXTRA_VIDEO_URI)
        if (!activeUri.isNullOrBlank()) {
            outState.putString(KEY_STATE_VIDEO_URI, activeUri)
        }
        val activePos = videoController.exoPlayer?.currentPosition?.coerceAtLeast(0L)
            ?: curState.positionMs
        outState.putLong(KEY_STATE_POSITION_MS, activePos)
        outState.putFloat(KEY_STATE_SPEED, curState.speed)
        outState.putBoolean(KEY_STATE_SUBTITLES_ENABLED, curState.subtitlesEnabled)
        outState.putInt(KEY_STATE_ASPECT_ORDINAL, curState.aspectMode.ordinal)
        outState.putBoolean(KEY_STATE_TOUCH_LOCKED, isTouchLocked)
        outState.putBoolean(KEY_STATE_MANUAL_LANDSCAPE, isManualLandscape)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        isManualLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (!isInPictureInPictureModeSafely()) {
            WindowInsetsControllerCompat(window, window.decorView).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        updatePipParamsIfSupported()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        launchFromIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        registerPipReceiverIfNeeded()
        binding.vpPlayerView.onResume()
    }

    override fun onStop() {
        super.onStop()
        unregisterPipReceiverIfNeeded()
        videoController.syncCurrentProgressToRepository()
        if (!isInPictureInPictureModeSafely() && !isChangingConfigurations) {
            videoController.pause()
        }
        if (!isInPictureInPictureModeSafely()) {
            binding.vpPlayerView.onPause()
        }
    }

    override fun onDestroy() {
        autoHideJob?.cancel()
        unlockPillJob?.cancel()
        feedbackJob?.cancel()
        launchIntentJob?.cancel()
        unregisterPipReceiverIfNeeded()
        if (::binding.isInitialized) {
            binding.vpPlayerView.player = null
        }
        if (::videoController.isInitialized) {
            videoController.release()
        }
        super.onDestroy()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (pipEnabledSetting &&
            isPipSupported() &&
            !isFinishing &&
            videoController.state.value.isPlaying
        ) {
            enterPictureInPicture()
        }
    }

    @Suppress("DEPRECATION")
    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            autoHideJob?.cancel()
            binding.vpHudContainer.visibility = View.GONE
            binding.btnVpUnlockOverlay.visibility = View.GONE
            binding.vpGestureFeedbackCard.visibility = View.GONE
        } else {
            showHudTemporarily()
        }
    }

    private fun setupSystemBarsAndInsets() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }

        val topBase = ArtworkBinderDp(12)
        val sideBase = ArtworkBinderDp(12)
        val bottomBase = ArtworkBinderDp(14)

        ViewCompat.setOnApplyWindowInsetsListener(binding.vpHudContainer) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            binding.vpTopBar.setPadding(
                sideBase + bars.left,
                topBase + bars.top,
                sideBase + bars.right,
                ArtworkBinderDp(18)
            )
            binding.vpBottomBar.setPadding(
                ArtworkBinderDp(14) + bars.left,
                ArtworkBinderDp(18),
                ArtworkBinderDp(14) + bars.right,
                bottomBase + bars.bottom
            )
            insets
        }
    }

    private fun setupPlayerViewAndControls() {
        val player = videoController.createPlayerIfNeeded()
        binding.vpPlayerView.player = player

        binding.btnVpBack.setOnClickListener { finish() }

        binding.btnVpFavorite.setOnClickListener {
            val current = videoController.state.value.video ?: return@setOnClickListener
            lifecycleScope.launch {
                app.videoRepository.toggleFavoriteVideo(current.contentUri, current.title)
            }
            resetAutoHideTimer()
        }

        val pipAvailable = isPipSupported()
        binding.btnVpPip.visibility = if (pipAvailable) View.VISIBLE else View.GONE
        binding.btnVpPip.setOnClickListener {
            enterPictureInPicture()
        }

        binding.btnVpMore.setOnClickListener { anchor ->
            showPlayerOverflowMenu(anchor)
        }

        binding.btnVpPrev.setOnClickListener {
            videoController.playPreviousInQueue()
            resetAutoHideTimer()
        }
        binding.btnVpNext.setOnClickListener {
            videoController.playNextInQueue()
            resetAutoHideTimer()
        }
        binding.btnVpRewind.setOnClickListener {
            videoController.skipBy(-seekSecondsSetting * 1000L)
            showTransientFeedback(R.drawable.ic_replay, "-$seekSecondsSetting s")
            resetAutoHideTimer()
        }
        binding.btnVpForward.setOnClickListener {
            videoController.skipBy(seekSecondsSetting * 1000L)
            showTransientFeedback(R.drawable.ic_forward, "+$seekSecondsSetting s")
            resetAutoHideTimer()
        }
        binding.btnVpPlayPause.setOnClickListener {
            videoController.togglePlayPause()
            updatePipParamsIfSupported()
            resetAutoHideTimer()
        }

        binding.vpSeekbar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = videoController.state.value.durationMs.coerceAtLeast(1L)
                    val targetPos = (dur * progress) / 1000L
                    binding.vpTimeCurrent.text = FormatUtils.formatDuration(targetPos)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isScrubbingSeekbar = true
                autoHideJob?.cancel()
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isScrubbingSeekbar = false
                val dur = videoController.state.value.durationMs.coerceAtLeast(0L)
                if (dur > 0L && seekBar != null) {
                    val targetPos = (dur * seekBar.progress) / 1000L
                    videoController.seekTo(targetPos)
                }
                resetAutoHideTimer()
            }
        })

        binding.chipVpSpeed.setOnClickListener { showSpeedPickerDialog() }
        binding.chipVpAspect.setOnClickListener {
            val nextAspect = videoController.cycleAspectMode()
            applyAspectMode(nextAspect)
            showTransientFeedback(R.drawable.ic_aspect_ratio, nextAspect.label)
            resetAutoHideTimer()
        }
        binding.chipVpRotate.setOnClickListener { toggleOrientation() }
        binding.chipVpSubtitles.setOnClickListener { showSubtitlePickerDialog() }
        binding.chipVpAudio.setOnClickListener { showAudioTrackPickerDialog() }
        binding.chipVpLock.setOnClickListener { setTouchLocked(true) }
        binding.btnVpUnlockOverlay.setOnClickListener { setTouchLocked(false) }

        binding.btnVpErrorClose.setOnClickListener { finish() }
        binding.btnVpErrorNext.setOnClickListener {
            if (!videoController.playNextInQueue()) {
                finish()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupTouchGestures() {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()

        val detector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true

                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    if (isTouchLocked) {
                        showUnlockOverlayBriefly()
                    } else if (hudVisible) {
                        hideHud()
                    } else {
                        showHudTemporarily()
                    }
                    return true
                }

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    if (isTouchLocked || !gesturesEnabledSetting) return false
                    val width = binding.vpGestureSurface.width.coerceAtLeast(1)
                    if (e.x < width / 2f) {
                        videoController.skipBy(-seekSecondsSetting * 1000L)
                        showTransientFeedback(R.drawable.ic_replay, "-$seekSecondsSetting s")
                    } else {
                        videoController.skipBy(seekSecondsSetting * 1000L)
                        showTransientFeedback(R.drawable.ic_forward, "+$seekSecondsSetting s")
                    }
                    return true
                }
            }
        )

        var startX = 0f
        var startY = 0f
        var dragMode = 0 // 0=none, 1=brightness, 2=volume, 3=scrub
        var startBrightness = 0.5f
        var startVolume = 0
        var maxVolume = 1
        var scrubStartPos = 0L
        var scrubTargetPos = 0L

        binding.vpGestureSurface.setOnTouchListener { view, event ->
            if (isInPictureInPictureModeSafely()) return@setOnTouchListener false

            detector.onTouchEvent(event)
            if (isTouchLocked || !gesturesEnabledSetting) return@setOnTouchListener true

            val width = view.width.coerceAtLeast(1)
            val height = view.height.coerceAtLeast(1)

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    dragMode = 0
                    val lpBrightness = window.attributes.screenBrightness
                    startBrightness = if (lpBrightness in 0.05f..1.0f) {
                        lpBrightness
                    } else {
                        val sysBrightness = runCatching {
                            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
                        }.getOrDefault(128)
                        (sysBrightness / 255f).coerceIn(0.05f, 1.0f)
                    }
                    maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    startVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                    scrubStartPos = videoController.state.value.positionMs
                    scrubTargetPos = scrubStartPos
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - startX
                    val dy = startY - event.y // positive when swiping UP
                    if (dragMode == 0 && (abs(dx) > touchSlop * 1.5f || abs(dy) > touchSlop * 1.5f)) {
                        dragMode = if (abs(dx) > abs(dy)) {
                            3
                        } else if (startX < width * 0.48f) {
                            1
                        } else {
                            2
                        }
                    }
                    when (dragMode) {
                        1 -> {
                            val delta = dy / (height * 0.65f)
                            val target = (startBrightness + delta).coerceIn(0.05f, 1.0f)
                            val lp = window.attributes
                            lp.screenBrightness = target
                            window.attributes = lp
                            val pct = ((target - 0.05f) / 0.95f * 100f).roundToInt().coerceIn(1, 100)
                            showTransientFeedback(R.drawable.ic_brightness, "$pct%")
                        }
                        2 -> {
                            val deltaSteps = ((dy / (height * 0.6f)) * maxVolume).roundToInt()
                            val targetVol = (startVolume + deltaSteps).coerceIn(0, maxVolume)
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                            val pct = ((targetVol.toFloat() / maxVolume.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
                            showTransientFeedback(R.drawable.ic_volume, "$pct%")
                        }
                        3 -> {
                            val dur = videoController.state.value.durationMs
                            if (dur > 0L) {
                                val deltaMs = ((dx / width.toFloat()) * 90_000f).toLong()
                                scrubTargetPos = (scrubStartPos + deltaMs).coerceIn(0L, dur)
                                val label = "${FormatUtils.formatDuration(scrubTargetPos)} / ${FormatUtils.formatDuration(dur)}"
                                showTransientFeedback(
                                    if (deltaMs >= 0) R.drawable.ic_forward else R.drawable.ic_replay,
                                    label
                                )
                            }
                        }
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragMode == 3 && scrubTargetPos != scrubStartPos) {
                        videoController.seekTo(scrubTargetPos)
                    }
                    dragMode = 0
                }
            }
            true
        }
    }

    private fun launchFromIntent(launchIntent: Intent) {
        val fallbackItem = extractVideoFromIntent(launchIntent) ?: run {
            finish()
            return
        }
        val queueUris = launchIntent.getStringArrayListExtra(EXTRA_QUEUE_URIS).orEmpty()
        val startFromBeginning = launchIntent.getBooleanExtra(EXTRA_START_FROM_BEGINNING, false)

        launchIntentJob?.cancel()
        launchIntentJob = lifecycleScope.launch {
            val prefs = app.preferences.getSnapshot()
            seekSecondsSetting = prefs.videoSeekSeconds
            gesturesEnabledSetting = prefs.videoGesturesEnabled
            pipEnabledSetting = prefs.videoPipEnabled
            binding.btnVpPip.visibility =
                if (pipEnabledSetting && isPipSupported()) View.VISIBLE else View.GONE
            binding.vpRewindSecondsBadge.text = seekSecondsSetting.toString()
            binding.vpForwardSecondsBadge.text = seekSecondsSetting.toString()

            val matchingSaved = restoredVideoUri == fallbackItem.contentUri
            val overridePos = if (matchingSaved && restoredPositionMs >= 0L) restoredPositionMs else null
            val effectiveSpeed = if (matchingSaved) restoredSpeed ?: prefs.videoDefaultSpeed else prefs.videoDefaultSpeed
            val effectiveSubs = if (matchingSaved) restoredSubtitlesEnabled ?: prefs.videoSubtitlesEnabled else prefs.videoSubtitlesEnabled
            val savedLandscape = if (matchingSaved) restoredManualLandscape else null
            restoredVideoUri = null
            restoredPositionMs = -1L
            restoredSpeed = null
            restoredSubtitlesEnabled = null
            restoredManualLandscape = null

            if (savedLandscape != null) {
                isManualLandscape = savedLandscape
                requestedOrientation = if (savedLandscape) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                }
            } else {
                applyInitialOrientation(prefs.videoOrientationMode, fallbackItem)
            }
            applySubtitleScale(prefs.videoSubtitleScale)

            val knownVideos = app.videoRepository.videos.first()
            val byUri = knownVideos.associateBy { it.contentUri }
            val cachedHistory = app.videoRepository.getCachedHistoryForVideo(fallbackItem.contentUri)
            val baseItem = byUri[fallbackItem.contentUri] ?: fallbackItem
            val resolvedItem = if (cachedHistory != null) {
                baseItem.copy(
                    lastPositionMs = cachedHistory.positionMs,
                    isFavorite = cachedHistory.isFavorite,
                    isCompleted = cachedHistory.isCompleted,
                    lastPlayedAtMs = cachedHistory.lastPlayedAtMs
                )
            } else {
                baseItem
            }
            val queue = if (queueUris.isNotEmpty()) {
                queueUris.mapNotNull { uri ->
                    if (uri == resolvedItem.contentUri) resolvedItem else byUri[uri]
                }.ifEmpty { listOf(resolvedItem) }
            } else {
                listOf(resolvedItem)
            }
            val startIndex = queue.indexOfFirst { it.contentUri == resolvedItem.contentUri }
                .coerceAtLeast(0)

            videoController.startPlayback(
                videos = queue,
                startIndex = startIndex,
                startFromBeginning = startFromBeginning,
                initialSpeed = effectiveSpeed,
                subtitlesEnabled = effectiveSubs,
                overridePositionMs = overridePos
            )
            showHudTemporarily()

            if (cachedHistory == null && byUri[fallbackItem.contentUri] == null) {
                val persisted = app.videoRepository.getHistoryForVideo(resolvedItem.contentUri)
                if (persisted != null) {
                    videoController.applyPersistedHistory(
                        targetUri = resolvedItem.contentUri,
                        positionMs = persisted.positionMs,
                        durationMs = persisted.durationMs,
                        isFavorite = persisted.isFavorite,
                        isCompleted = persisted.isCompleted,
                        allowResumeSeek = overridePos == null && !startFromBeginning
                    )
                }
            }
        }
    }

    private fun observePlayerState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    videoController.state.collect { state ->
                        renderUiState(state)
                    }
                }
                launch {
                    app.videoRepository.favoriteVideoUris.collect { favUris ->
                        val uri = videoController.state.value.video?.contentUri ?: return@collect
                        val isFav = uri in favUris
                        videoController.updateFavoriteFlag(isFav)
                        renderFavoriteButton(isFav)
                    }
                }
                launch {
                    app.gamingEngine.engineSpec.collect { spec ->
                        val tier = AuroraGlassTier.fromEngineMode(spec.mode)
                        binding.btnVpBack.glassTier = tier
                        binding.btnVpFavorite.glassTier = tier
                        binding.btnVpPip.glassTier = tier
                        binding.btnVpMore.glassTier = tier
                        binding.btnVpPrev.glassTier = tier
                        binding.btnVpRewind.glassTier = tier
                        binding.btnVpForward.glassTier = tier
                        binding.btnVpNext.glassTier = tier
                        binding.chipVpSpeed.glassTier = tier
                        binding.chipVpAspect.glassTier = tier
                        binding.chipVpRotate.glassTier = tier
                        binding.chipVpSubtitles.glassTier = tier
                        binding.chipVpAudio.glassTier = tier
                        binding.chipVpLock.glassTier = tier
                        binding.vpGestureFeedbackCard.glassTier = tier
                        binding.vpErrorCard.glassTier = tier
                        binding.btnVpUnlockOverlay.glassTier = tier
                    }
                }
                launch {
                    app.preferences.prefsFlow.collect { prefs ->
                        com.example.ui.common.AuroraPersonalizationRuntime.syncFromPrefs(prefs)
                        binding.btnVpBack.refreshPersonalization()
                        binding.btnVpFavorite.refreshPersonalization()
                        binding.btnVpPip.refreshPersonalization()
                        binding.btnVpMore.refreshPersonalization()
                        binding.btnVpPrev.refreshPersonalization()
                        binding.btnVpRewind.refreshPersonalization()
                        binding.btnVpForward.refreshPersonalization()
                        binding.btnVpNext.refreshPersonalization()
                        binding.chipVpSpeed.refreshPersonalization()
                        binding.chipVpAspect.refreshPersonalization()
                        binding.chipVpRotate.refreshPersonalization()
                        binding.chipVpSubtitles.refreshPersonalization()
                        binding.chipVpAudio.refreshPersonalization()
                        binding.chipVpLock.refreshPersonalization()
                        binding.vpGestureFeedbackCard.refreshPersonalization()
                        binding.vpErrorCard.refreshPersonalization()
                        binding.btnVpUnlockOverlay.refreshPersonalization()
                    }
                }
            }
        }
    }

    private fun renderUiState(state: VideoPlayerUiState) {
        val video = state.video
        val diag = state.diagnostics
        val w = diag?.videoWidth?.takeIf { it > 0 } ?: video?.width ?: 0
        val h = diag?.videoHeight?.takeIf { it > 0 } ?: video?.height ?: 0
        val sleepMinutesLeft = if (state.sleepTimerRemainingMs > 0L) {
            ((state.sleepTimerRemainingMs + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
        } else {
            0
        }
        val headerKey = "${video?.contentUri}|${video?.title}|$w|$h|${state.speed}|${state.subtitlesEnabled}|" +
            "${diag?.externalSubtitleName}|${state.isPlaying}|${state.isBuffering}|${state.errorMessage}|" +
            "${state.hasNext}|${state.aspectMode}|${state.subtitleTracks.size}|${state.audioTracks.size}|" +
            "${video?.isFavorite}|$sleepMinutesLeft|${state.sleepAfterCurrentVideo}"

        if (lastAppliedAspectMode != state.aspectMode) {
            lastAppliedAspectMode = state.aspectMode
            applyAspectMode(state.aspectMode)
        }

        if (lastVideoHeaderKey != headerKey) {
            lastVideoHeaderKey = headerKey
            binding.vpTitle.text = video?.title ?: "Reproductor de vídeo"

            val metaParts = buildList {
                if (w > 0 && h > 0) add("${h}p")
                add(String.format(Locale.getDefault(), "%.2gx", state.speed))
                if (!state.subtitlesEnabled) {
                    add("Subt. desact.")
                } else if (!diag?.externalSubtitleName.isNullOrBlank()) {
                    add("Subt. ext.")
                }
                if (sleepMinutesLeft > 0) {
                    add("Apagado ${sleepMinutesLeft}m")
                } else if (state.sleepAfterCurrentVideo) {
                    add("Al fin vídeo")
                }
            }
            binding.vpSubtitleMeta.text = metaParts.joinToString(" · ")

            binding.btnVpPlayPause.setImageResource(
                if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
            )
            binding.vpBufferingSpinner.visibility =
                if (state.isBuffering && state.errorMessage == null) View.VISIBLE else View.GONE

            if (state.errorMessage != null) {
                binding.vpErrorCard.visibility = View.VISIBLE
                binding.vpErrorText.text = state.errorMessage
                binding.btnVpErrorNext.visibility = if (state.hasNext) View.VISIBLE else View.GONE
            } else {
                binding.vpErrorCard.visibility = View.GONE
            }

            binding.btnVpNext.isEnabled = state.hasNext
            binding.chipVpSpeed.setLabel(String.format(Locale.getDefault(), "%.2gx", state.speed))
            binding.chipVpAspect.setLabel(state.aspectMode.label)
            binding.chipVpSubtitles.isSelected = state.subtitlesEnabled && state.subtitleTracks.isNotEmpty()
            binding.chipVpAudio.isEnabled = state.audioTracks.isNotEmpty()
            renderFavoriteButton(video?.isFavorite == true)

            val pipKey = "${state.isPlaying}|${video?.contentUri}|$w|$h"
            if (lastPipParamsKey != pipKey) {
                lastPipParamsKey = pipKey
                updatePipParamsIfSupported()
            }
        }

        binding.btnVpPrev.isEnabled = state.hasPrevious || state.positionMs > 4_000L

        if (!isScrubbingSeekbar) {
            binding.vpTimeCurrent.text = FormatUtils.formatDuration(state.positionMs)
            binding.vpTimeTotal.text = FormatUtils.formatDuration(state.durationMs)
            val progress = if (state.durationMs > 0L) {
                ((state.positionMs * 1000L) / state.durationMs).toInt().coerceIn(0, 1000)
            } else {
                0
            }
            binding.vpSeekbar.progress = progress
        }
    }

    private fun renderFavoriteButton(isFavorite: Boolean) {
        binding.btnVpFavorite.setImageResource(
            if (isFavorite) R.drawable.ic_favorite else R.drawable.ic_favorite_border
        )
        binding.btnVpFavorite.setColorFilter(
            AuroraThemeColors.resolve(
                this,
                if (isFavorite) R.attr.auroraColorAccent else R.attr.auroraColorTextPrimary,
                if (isFavorite) R.color.aurora_ice_cyan else R.color.aurora_soft_white
            )
        )
    }

    private fun showHudTemporarily() {
        if (isTouchLocked || isInPictureInPictureModeSafely()) return
        hudVisible = true
        binding.vpHudContainer.visibility = View.VISIBLE
        binding.vpHudContainer.alpha = 1f
        resetAutoHideTimer()
    }

    private fun hideHud() {
        autoHideJob?.cancel()
        hudVisible = false
        binding.vpHudContainer.visibility = View.GONE
    }

    private fun resetAutoHideTimer() {
        autoHideJob?.cancel()
        if (!hudVisible || isTouchLocked || isInPictureInPictureModeSafely()) return
        if (!videoController.state.value.isPlaying) return
        autoHideJob = lifecycleScope.launch {
            delay(3_500L)
            if (!isScrubbingSeekbar && videoController.state.value.isPlaying && !isTouchLocked) {
                hideHud()
            }
        }
    }

    private fun setTouchLocked(locked: Boolean) {
        isTouchLocked = locked
        if (locked) {
            hideHud()
            showUnlockOverlayBriefly()
        } else {
            unlockPillJob?.cancel()
            binding.btnVpUnlockOverlay.visibility = View.GONE
            showHudTemporarily()
        }
    }

    private fun showUnlockOverlayBriefly() {
        unlockPillJob?.cancel()
        binding.btnVpUnlockOverlay.visibility = View.VISIBLE
        unlockPillJob = lifecycleScope.launch {
            delay(2_500L)
            if (isTouchLocked) {
                binding.btnVpUnlockOverlay.visibility = View.GONE
            }
        }
    }

    private fun showTransientFeedback(iconRes: Int, text: String) {
        feedbackJob?.cancel()
        binding.vpGestureFeedbackIcon.setImageResource(iconRes)
        binding.vpGestureFeedbackText.text = text
        binding.vpGestureFeedbackCard.visibility = View.VISIBLE
        feedbackJob = lifecycleScope.launch {
            delay(900L)
            binding.vpGestureFeedbackCard.visibility = View.GONE
        }
    }

    private fun applyAspectMode(mode: VideoAspectMode) {
        binding.vpPlayerView.resizeMode = when (mode) {
            VideoAspectMode.FIT_VIDEO -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            VideoAspectMode.FIT_SCREEN -> AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH
            VideoAspectMode.CROP_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            VideoAspectMode.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        }
    }

    private fun applyInitialOrientation(mode: VideoOrientationMode, video: VideoItem) {
        when (mode) {
            VideoOrientationMode.LANDSCAPE -> {
                isManualLandscape = true
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
            VideoOrientationMode.PORTRAIT -> {
                isManualLandscape = false
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }
            VideoOrientationMode.AUTO -> {
                val isWide = video.width > video.height && video.width > 0
                isManualLandscape = isWide
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    private fun toggleOrientation() {
        val currentOrient = resources.configuration.orientation
        isManualLandscape = currentOrient != Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (isManualLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
        showTransientFeedback(
            R.drawable.ic_screen_rotation,
            if (isManualLandscape) "Horizontal" else "Vertical"
        )
        resetAutoHideTimer()
    }

    private fun applySubtitleScale(scale: Float) {
        binding.vpPlayerView.subtitleView?.setFractionalTextSize(
            SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * scale.coerceIn(0.75f, 1.5f)
        )
    }

    private fun showSpeedPickerDialog() {
        val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        val labels = speeds.map { "${it}x" }.toTypedArray()
        val currentIdx = speeds.indexOfFirst { abs(it - videoController.state.value.speed) < 0.05f }
            .coerceAtLeast(2)
        GlassDialog.builder(this)
            .setTitle("Velocidad de reproducción")
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                val chosen = speeds[which]
                videoController.setSpeed(chosen)
                showTransientFeedback(R.drawable.ic_forward, "${chosen}x")
                dialog.dismiss()
                resetAutoHideTimer()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showAudioTrackPickerDialog() {
        val tracks = videoController.state.value.audioTracks
        if (tracks.isEmpty()) {
            GlassDialog.builder(this)
                .setTitle("Pistas de audio")
                .setMessage("No se detectaron pistas de audio adicionales en este archivo.")
                .setPositiveButton("Cerrar", null)
                .show()
            return
        }
        val labels = tracks.map {
            if (it.detail.isNotBlank()) "${it.label} (${it.detail})" else it.label
        }.toTypedArray()
        val selectedIdx = tracks.indexOfFirst { it.isSelected }.coerceAtLeast(0)
        GlassDialog.builder(this)
            .setTitle("Pistas de audio")
            .setSingleChoiceItems(labels, selectedIdx) { dialog, which ->
                videoController.selectAudioTrack(tracks[which])
                dialog.dismiss()
                resetAutoHideTimer()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showSubtitlePickerDialog() {
        val state = videoController.state.value
        val tracks = state.subtitleTracks
        val options = ArrayList<String>()
        options.add("Desactivar subtítulos")
        tracks.forEach { t ->
            options.add(if (t.detail.isNotBlank()) "${t.label} (${t.detail})" else t.label)
        }
        val checked = if (!state.subtitlesEnabled) {
            0
        } else {
            val idx = tracks.indexOfFirst { it.isSelected }
            if (idx >= 0) idx + 1 else 0
        }

        GlassDialog.builder(this)
            .setTitle("Subtítulos")
            .setSingleChoiceItems(options.toTypedArray(), checked) { dialog, which ->
                if (which == 0) {
                    videoController.setSubtitlesEnabled(false)
                } else {
                    videoController.selectSubtitleTrack(tracks[which - 1])
                }
                dialog.dismiss()
                resetAutoHideTimer()
            }
            .setNeutralButton("Cargar .SRT / .VTT") { _, _ ->
                subtitlePickerLauncher.launch(
                    arrayOf("application/x-subrip", "text/vtt", "text/plain", "*/*")
                )
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showPlayerOverflowMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, "Pistas de audio")
            menu.add(0, 2, 1, "Subtítulos / cargar .SRT/.VTT")
            menu.add(0, 5, 2, "Temporizador de apagado")
            menu.add(0, 3, 3, "Detalles técnicos reales")
            menu.add(0, 4, 4, "Compartir vídeo")
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> { showAudioTrackPickerDialog(); true }
                    2 -> { showSubtitlePickerDialog(); true }
                    3 -> { showTechnicalDiagnosticsDialog(); true }
                    4 -> {
                        videoController.state.value.video?.let { v ->
                            VideoArtworkBinder.shareVideo(this@VideoPlayerActivity, v)
                        }
                        true
                    }
                    5 -> { showSleepTimerDialog(); true }
                    else -> false
                }
            }
            show()
        }
    }

    private fun showSleepTimerDialog() {
        val state = videoController.state.value
        val hasActive = state.sleepTimerRemainingMs > 0L || state.sleepAfterCurrentVideo
        val options = buildList {
            add("15 minutos")
            add("30 minutos")
            add("45 minutos")
            add("60 minutos")
            add("Al finalizar este vídeo")
            if (hasActive) add("Desactivar temporizador")
        }.toTypedArray()

        GlassDialog.builder(this)
            .setTitle("Temporizador de apagado")
            .setItems(options) { dialog, which ->
                when (which) {
                    0 -> {
                        videoController.startSleepTimer(15)
                        showTransientFeedback(R.drawable.ic_timer, "Apagado 15m")
                    }
                    1 -> {
                        videoController.startSleepTimer(30)
                        showTransientFeedback(R.drawable.ic_timer, "Apagado 30m")
                    }
                    2 -> {
                        videoController.startSleepTimer(45)
                        showTransientFeedback(R.drawable.ic_timer, "Apagado 45m")
                    }
                    3 -> {
                        videoController.startSleepTimer(60)
                        showTransientFeedback(R.drawable.ic_timer, "Apagado 60m")
                    }
                    4 -> {
                        videoController.toggleSleepAfterCurrentVideo()
                        val msg = if (videoController.state.value.sleepAfterCurrentVideo) {
                            "Pausa al fin"
                        } else {
                            "Desactivado"
                        }
                        showTransientFeedback(R.drawable.ic_timer, msg)
                    }
                    else -> {
                        videoController.cancelSleepTimer()
                        showTransientFeedback(R.drawable.ic_timer, "Desactivado")
                    }
                }
                dialog.dismiss()
                resetAutoHideTimer()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showTechnicalDiagnosticsDialog() {
        val state = videoController.state.value
        val video = state.video ?: return
        val diag = state.diagnostics
        val w = diag?.videoWidth?.takeIf { it > 0 } ?: video.width
        val h = diag?.videoHeight?.takeIf { it > 0 } ?: video.height
        val vMime = diag?.videoMime?.takeIf { it.isNotBlank() } ?: video.mimeType

        val message = buildString {
            appendLine("Título: ${video.title}")
            if (video.displayName.isNotBlank()) appendLine("Archivo: ${video.displayName}")
            if (w > 0 && h > 0) appendLine("Resolución real: ${w}x${h}")
            if (vMime.isNotBlank()) appendLine("Códec / contenedor: $vMime")
            if (diag != null && diag.frameRate > 0f) {
                appendLine(String.format(Locale.getDefault(), "FPS: %.2f", diag.frameRate))
            }
            if (diag != null && diag.videoBitrate > 0) {
                appendLine("Bitrate vídeo: ${diag.videoBitrate / 1000} kbps")
            }
            if (diag != null && diag.audioMime.isNotBlank()) {
                val ch = if (diag.audioChannels > 0) " · ${diag.audioChannels} ch" else ""
                val sr = if (diag.audioSampleRate > 0) " · ${diag.audioSampleRate / 1000} kHz" else ""
                appendLine("Audio activo: ${diag.audioMime}$ch$sr")
            }
            if (video.sizeBytes > 0L) {
                appendLine("Tamaño: ${FormatUtils.formatFileSize(video.sizeBytes)}")
            }
            val extSub = diag?.externalSubtitleName
            if (!extSub.isNullOrBlank()) {
                appendLine("Subtítulo externo: $extSub")
            }
            append("Origen: ${if (video.isSafSource) "Carpeta SAF" else "MediaStore local"}")
        }.trimEnd()

        GlassDialog.builder(this)
            .setTitle("Detalles técnicos")
            .setMessage(message)
            .setPositiveButton("Cerrar", null)
            .show()
    }

    private fun isPipSupported(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }

    private fun isInPictureInPictureModeSafely(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode
    }

    private fun buildPipParams(): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val state = videoController.state.value
        val w = (state.diagnostics?.videoWidth?.takeIf { it > 0 } ?: state.video?.width ?: 16).coerceAtLeast(1)
        val h = (state.diagnostics?.videoHeight?.takeIf { it > 0 } ?: state.video?.height ?: 9).coerceAtLeast(1)
        val rawRatio = w.toFloat() / h.toFloat()
        val aspectRatio = when {
            rawRatio < 0.45f -> Rational(1, 2)
            rawRatio > 2.35f -> Rational(235, 100)
            else -> Rational(w, h)
        }

        val isPlaying = state.isPlaying
        val playPauseIntent = PendingIntent.getBroadcast(
            this,
            101,
            Intent(ACTION_PIP_TOGGLE_PLAY).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val icon = Icon.createWithResource(
            this,
            if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        )
        val actionTitle = if (isPlaying) "Pausar" else "Reproducir"
        val action = RemoteAction(icon, actionTitle, actionTitle, playPauseIntent)

        val rect = Rect()
        binding.vpPlayerView.getGlobalVisibleRect(rect)

        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(aspectRatio)
            .setActions(listOf(action))
        if (!rect.isEmpty) {
            builder.setSourceRectHint(rect)
        }
        return builder.build()
    }

    private fun updatePipParamsIfSupported() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isPipSupported()) {
            buildPipParams()?.let { params ->
                runCatching { setPictureInPictureParams(params) }
            }
        }
    }

    private fun enterPictureInPicture() {
        if (!isPipSupported() || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val params = buildPipParams() ?: return
        autoHideJob?.cancel()
        binding.vpHudContainer.visibility = View.GONE
        binding.btnVpUnlockOverlay.visibility = View.GONE
        runCatching { enterPictureInPictureMode(params) }
    }

    private fun registerPipReceiverIfNeeded() {
        if (pipReceiverRegistered || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        ContextCompat.registerReceiver(
            this,
            pipActionReceiver,
            IntentFilter(ACTION_PIP_TOGGLE_PLAY),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        pipReceiverRegistered = true
    }

    private fun unregisterPipReceiverIfNeeded() {
        if (!pipReceiverRegistered) return
        runCatching { unregisterReceiver(pipActionReceiver) }
        pipReceiverRegistered = false
    }

    private fun resolveUriDisplayName(uri: Uri): String? {
        return runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment
    }

    private fun extractVideoFromIntent(source: Intent): VideoItem? {
        val uri = source.getStringExtra(EXTRA_VIDEO_URI) ?: return null
        return VideoItem(
            id = source.getLongExtra(EXTRA_VIDEO_ID, uri.hashCode().toLong()),
            contentUri = uri,
            title = source.getStringExtra(EXTRA_VIDEO_TITLE) ?: "Vídeo local",
            displayName = source.getStringExtra(EXTRA_VIDEO_DISPLAY_NAME) ?: "Vídeo",
            durationMs = source.getLongExtra(EXTRA_VIDEO_DURATION_MS, 0L),
            sizeBytes = source.getLongExtra(EXTRA_VIDEO_SIZE_BYTES, 0L),
            width = source.getIntExtra(EXTRA_VIDEO_WIDTH, 0),
            height = source.getIntExtra(EXTRA_VIDEO_HEIGHT, 0),
            mimeType = source.getStringExtra(EXTRA_VIDEO_MIME) ?: "",
            folderPath = source.getStringExtra(EXTRA_VIDEO_FOLDER_PATH) ?: "",
            folderName = source.getStringExtra(EXTRA_VIDEO_FOLDER_NAME) ?: "",
            dateAddedSec = source.getLongExtra(EXTRA_VIDEO_DATE_SEC, 0L),
            isSafSource = source.getBooleanExtra(EXTRA_VIDEO_IS_SAF, false),
            lastPositionMs = source.getLongExtra(EXTRA_VIDEO_LAST_POS_MS, 0L),
            isFavorite = source.getBooleanExtra(EXTRA_VIDEO_IS_FAVORITE, false),
            isCompleted = source.getBooleanExtra(EXTRA_VIDEO_IS_COMPLETED, false),
            lastPlayedAtMs = source.getLongExtra(EXTRA_VIDEO_LAST_PLAYED_MS, 0L)
        )
    }

    private fun ArtworkBinderDp(dp: Int): Int =
        (dp * resources.displayMetrics.density).toInt()

    companion object {
        private const val ACTION_PIP_TOGGLE_PLAY = "com.example.action.VIDEO_PIP_TOGGLE_PLAY"
        private const val KEY_STATE_VIDEO_URI = "state_video_uri"
        private const val KEY_STATE_POSITION_MS = "state_position_ms"
        private const val KEY_STATE_SPEED = "state_speed"
        private const val KEY_STATE_SUBTITLES_ENABLED = "state_subtitles_enabled"
        private const val KEY_STATE_ASPECT_ORDINAL = "state_aspect_ordinal"
        private const val KEY_STATE_TOUCH_LOCKED = "state_touch_locked"
        private const val KEY_STATE_MANUAL_LANDSCAPE = "state_manual_landscape"

        const val EXTRA_VIDEO_ID = "extra_video_id"
        const val EXTRA_VIDEO_URI = "extra_video_uri"
        const val EXTRA_VIDEO_TITLE = "extra_video_title"
        const val EXTRA_VIDEO_DISPLAY_NAME = "extra_video_display_name"
        const val EXTRA_VIDEO_DURATION_MS = "extra_video_duration_ms"
        const val EXTRA_VIDEO_SIZE_BYTES = "extra_video_size_bytes"
        const val EXTRA_VIDEO_WIDTH = "extra_video_width"
        const val EXTRA_VIDEO_HEIGHT = "extra_video_height"
        const val EXTRA_VIDEO_MIME = "extra_video_mime"
        const val EXTRA_VIDEO_FOLDER_PATH = "extra_video_folder_path"
        const val EXTRA_VIDEO_FOLDER_NAME = "extra_video_folder_name"
        const val EXTRA_VIDEO_DATE_SEC = "extra_video_date_sec"
        const val EXTRA_VIDEO_IS_SAF = "extra_video_is_saf"
        const val EXTRA_VIDEO_LAST_POS_MS = "extra_video_last_pos_ms"
        const val EXTRA_VIDEO_IS_FAVORITE = "extra_video_is_favorite"
        const val EXTRA_VIDEO_IS_COMPLETED = "extra_video_is_completed"
        const val EXTRA_VIDEO_LAST_PLAYED_MS = "extra_video_last_played_ms"
        const val EXTRA_START_FROM_BEGINNING = "extra_start_from_beginning"
        const val EXTRA_QUEUE_URIS = "extra_queue_uris"

        fun createIntent(
            context: Context,
            video: VideoItem,
            startFromBeginning: Boolean = false,
            queueUris: List<String> = emptyList()
        ): Intent {
            return Intent(context, VideoPlayerActivity::class.java).apply {
                putExtra(EXTRA_VIDEO_ID, video.id)
                putExtra(EXTRA_VIDEO_URI, video.contentUri)
                putExtra(EXTRA_VIDEO_TITLE, video.title)
                putExtra(EXTRA_VIDEO_DISPLAY_NAME, video.displayName)
                putExtra(EXTRA_VIDEO_DURATION_MS, video.durationMs)
                putExtra(EXTRA_VIDEO_SIZE_BYTES, video.sizeBytes)
                putExtra(EXTRA_VIDEO_WIDTH, video.width)
                putExtra(EXTRA_VIDEO_HEIGHT, video.height)
                putExtra(EXTRA_VIDEO_MIME, video.mimeType)
                putExtra(EXTRA_VIDEO_FOLDER_PATH, video.folderPath)
                putExtra(EXTRA_VIDEO_FOLDER_NAME, video.folderName)
                putExtra(EXTRA_VIDEO_DATE_SEC, video.dateAddedSec)
                putExtra(EXTRA_VIDEO_IS_SAF, video.isSafSource)
                putExtra(EXTRA_VIDEO_LAST_POS_MS, video.lastPositionMs)
                putExtra(EXTRA_VIDEO_IS_FAVORITE, video.isFavorite)
                putExtra(EXTRA_VIDEO_IS_COMPLETED, video.isCompleted)
                putExtra(EXTRA_VIDEO_LAST_PLAYED_MS, video.lastPlayedAtMs)
                putExtra(EXTRA_START_FROM_BEGINNING, startFromBeginning)
                if (queueUris.isNotEmpty()) {
                    putStringArrayListExtra(EXTRA_QUEUE_URIS, ArrayList(queueUris))
                }
            }
        }
    }
}
