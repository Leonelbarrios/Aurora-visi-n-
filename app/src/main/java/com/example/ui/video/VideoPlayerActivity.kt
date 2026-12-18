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
import android.util.Log
import android.util.Rational
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.PopupMenu
import android.widget.SeekBar
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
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
import com.example.core.SafPermissionHelper
import com.example.core.SafRegrantOutcome
import com.example.core.SafSourceOrigin
import com.example.databinding.ActivityVideoPlayerBinding
import com.example.domain.model.VideoAspectMode
import com.example.domain.model.VideoItem
import com.example.domain.model.VideoOrientationMode
import com.example.library.VideoMediaScanner
import com.example.playback.VideoErrorType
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
import kotlinx.coroutines.withTimeoutOrNull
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
    private var metadataEnrichJob: Job? = null
    private var lastVideoHeaderKey: String? = null
    private var lastPipParamsKey: String? = null
    private var lastAppliedAspectMode: VideoAspectMode? = null

    private var restoredVideoUri: String? = null
    private var restoredQueueIndex: Int = -1
    private var restoredPositionMs: Long = -1L
    private var restoredSpeed: Float? = null
    private var restoredSubtitlesEnabled: Boolean? = null
    private var restoredAspectOrdinal: Int = -1
    private var restoredTouchLocked: Boolean = false
    private var restoredManualLandscape: Boolean? = null
    private var restoredQueueSessionId: String? = null
    private var restoredExternalSubUri: String? = null
    private var restoredExternalSubName: String? = null
    private var activeQueueSessionId: String? = null
    private var acquiredSessionId: String? = null
    private var pendingRegrantTreeUri: String? = null

    @VisibleForTesting
    internal var lastQueuePersistErrorForTest: String? = null

    @VisibleForTesting
    internal var lastSafRegrantOutcomeForTest: SafRegrantOutcome? = null

    @VisibleForTesting
    internal var lastUnknownOriginRecoveryShownForTest: Boolean = false

    private val subtitlePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            SafPermissionHelper.takePersistableReadPermission(this, uri)
            val displayName = resolveUriDisplayName(uri)
            videoController.attachExternalSubtitle(uri, displayName)
            Snackbar.make(binding.root, "Subtítulo cargado: ${displayName ?: "archivo"}", Snackbar.LENGTH_SHORT).show()
        }
    }

    private val safRegrantLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            lifecycleScope.launch {
                handleSafRegrantSelection(uri)
            }
        }
    }

    private fun resolveExpectedTreeForCurrentVideo(knownVideoSafUris: Set<String>): String? {
        val current = videoController.state.value.video ?: return null
        return SafPermissionHelper.resolveExpectedTreeUriForVideo(
            videoUriString = current.contentUri,
            folderPath = current.folderPath,
            knownSafTreeUris = knownVideoSafUris
        )
    }

    @VisibleForTesting
    internal fun setPendingRegrantTreeUriForTest(treeUri: String?) {
        pendingRegrantTreeUri = treeUri
    }

    @VisibleForTesting
    internal suspend fun handleSafRegrantSelection(uri: Uri): SafRegrantOutcome {
        val granted = SafPermissionHelper.takePersistableReadPermission(this, uri)
        if (!granted) {
            Snackbar.make(
                binding.root,
                "No se pudo conservar el permiso persistente de esa carpeta.",
                Snackbar.LENGTH_LONG
            ).show()
            return SafRegrantOutcome.NoPermissionPersisted.also { lastSafRegrantOutcomeForTest = it }
        }

        val snap = app.preferences.getSnapshot()
        val expectedTree = pendingRegrantTreeUri
            ?: resolveExpectedTreeForCurrentVideo(snap.videoSafFolderUris)
        val selectedStr = uri.toString()
        val curUri = videoController.state.value.video?.contentUri

        if (!expectedTree.isNullOrBlank() &&
            !SafPermissionHelper.isSameSafTree(expectedTree, selectedStr)
        ) {
            val usedByAny = snap.safFolderUris + snap.videoSafFolderUris
            SafPermissionHelper.releasePersistableReadPermissionIfUnused(
                this,
                selectedStr,
                usedByAny
            )
            Snackbar.make(
                binding.root,
                "Carpeta incorrecta. Selecciona nuevamente la carpeta original del vídeo para recuperar el acceso.",
                Snackbar.LENGTH_LONG
            ).show()
            return SafRegrantOutcome.WrongFolderSelected(
                expectedTreeUri = expectedTree,
                selectedTreeUri = selectedStr
            ).also { lastSafRegrantOutcomeForTest = it }
        }

        if (expectedTree.isNullOrBlank()) {
            val accessible = !curUri.isNullOrBlank() &&
                VideoMediaScanner(this).isContentUriAccessible(curUri)
            if (!accessible) {
                val usedByAny = snap.safFolderUris + snap.videoSafFolderUris
                SafPermissionHelper.releasePersistableReadPermissionIfUnused(
                    this,
                    selectedStr,
                    usedByAny
                )
                Snackbar.make(
                    binding.root,
                    "La carpeta elegida no desbloqueó este archivo. Selecciona la carpeta exacta que lo contiene.",
                    Snackbar.LENGTH_LONG
                ).show()
                return SafRegrantOutcome.WrongFolderSelected(
                    expectedTreeUri = curUri.orEmpty(),
                    selectedTreeUri = selectedStr
                ).also { lastSafRegrantOutcomeForTest = it }
            }
        }

        val canonicalToSave = expectedTree?.takeIf { it.isNotBlank() } ?: selectedStr
        app.preferences.addVideoSafFolder(canonicalToSave)
        app.videoRepository.validateVideoSafAccess()
        pendingRegrantTreeUri = null

        if (!curUri.isNullOrBlank() && VideoMediaScanner(this).isContentUriAccessible(curUri)) {
            videoController.retryCurrentPlayback()
        } else {
            Snackbar.make(
                binding.root,
                "Permiso de la carpeta restaurado. Pulsa Reintentar para reproducir el archivo.",
                Snackbar.LENGTH_LONG
            ).show()
        }
        return SafRegrantOutcome.Recovered(canonicalToSave).also { lastSafRegrantOutcomeForTest = it }
    }

    private fun persistQueueSessionProgressAsync(
        sessionId: String,
        index: Int,
        activeUri: String?,
        posMs: Long
    ) {
        app.appScope.launch {
            val result = app.videoRepository.updatePlaybackQueuePosition(
                sessionId = sessionId,
                currentIndex = index,
                activeVideoUri = activeUri,
                positionMs = posMs
            )
            result.onFailure { err ->
                Log.w(
                    "VideoPlayerActivity",
                    "Failed to persist queue progress for session=$sessionId idx=$index posMs=$posMs",
                    err
                )
                lastQueuePersistErrorForTest = err.message ?: err.javaClass.simpleName
            }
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
        app = application as AuroraApplication
        val initialPrefs = app.preferences.getInitialSnapshotBlocking()
        com.example.ui.common.AuroraThemeResolver.applyThemeToActivity(
            activity = this,
            themePreference = initialPrefs.themePreference,
            themePreset = initialPrefs.themePreset,
            accentStyle = initialPrefs.accentStyle
        )
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityVideoPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        videoController = VideoPlayerController(
            context = this,
            videoRepository = app.videoRepository,
            mediaCoordinator = app.mediaCoordinator,
            gamingModeController = app.gamingModeController
        ).apply {
            onQueuePlaybackUpdated = { index, activeUri, posMs ->
                val sessionId = activeQueueSessionId
                if (!sessionId.isNullOrBlank()) {
                    persistQueueSessionProgressAsync(sessionId, index, activeUri, posMs)
                }
            }
        }

        val hasSavedState = savedInstanceState != null
        if (savedInstanceState != null) {
            restoredVideoUri = savedInstanceState.getString(KEY_STATE_VIDEO_URI)
            restoredQueueIndex = savedInstanceState.getInt(KEY_STATE_CURRENT_INDEX, -1)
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
            restoredQueueSessionId = savedInstanceState.getString(KEY_STATE_QUEUE_SESSION_ID)
            restoredExternalSubUri = savedInstanceState.getString(KEY_STATE_EXTERNAL_SUB_URI)
            restoredExternalSubName = savedInstanceState.getString(KEY_STATE_EXTERNAL_SUB_NAME)
            pendingRegrantTreeUri = savedInstanceState.getString(KEY_STATE_PENDING_REGRANT_TREE_URI)
        }

        val initialFallback = extractVideoFromIntent(intent)
        val initialSavedLandscape = if (hasSavedState) restoredManualLandscape else null
        if (initialSavedLandscape != null) {
            isManualLandscape = initialSavedLandscape
            setRequestedOrientationIfChanged(
                if (initialSavedLandscape) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                }
            )
        } else if (initialFallback != null) {
            applyInitialOrientation(initialPrefs.videoOrientationMode, initialFallback)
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
        launchFromIntent(
            launchIntent = intent,
            isSavedStateRestore = hasSavedState,
            isNewIntent = false,
            applyOrientation = false
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::videoController.isInitialized) return
        val curState = videoController.state.value
        val activeUri = curState.video?.contentUri ?: intent?.getStringExtra(EXTRA_VIDEO_URI)
        if (!activeUri.isNullOrBlank()) {
            outState.putString(KEY_STATE_VIDEO_URI, activeUri)
        }
        outState.putInt(KEY_STATE_CURRENT_INDEX, videoController.currentQueueIndex())
        val activePos = videoController.exoPlayer?.currentPosition?.coerceAtLeast(0L)
            ?: curState.positionMs
        outState.putLong(KEY_STATE_POSITION_MS, activePos)
        outState.putFloat(KEY_STATE_SPEED, curState.speed)
        outState.putBoolean(KEY_STATE_SUBTITLES_ENABLED, curState.subtitlesEnabled)
        outState.putInt(KEY_STATE_ASPECT_ORDINAL, curState.aspectMode.ordinal)
        outState.putBoolean(KEY_STATE_TOUCH_LOCKED, isTouchLocked)
        outState.putBoolean(KEY_STATE_MANUAL_LANDSCAPE, isManualLandscape)
        val sessionToSave = activeQueueSessionId ?: intent?.getStringExtra(EXTRA_QUEUE_SESSION_ID)
        if (!sessionToSave.isNullOrBlank()) {
            outState.putString(KEY_STATE_QUEUE_SESSION_ID, sessionToSave)
        }
        videoController.currentExternalSubtitle()?.let { (subUri, subName) ->
            outState.putString(KEY_STATE_EXTERNAL_SUB_URI, subUri.toString())
            if (!subName.isNullOrBlank()) {
                outState.putString(KEY_STATE_EXTERNAL_SUB_NAME, subName)
            }
        }
        if (!pendingRegrantTreeUri.isNullOrBlank()) {
            outState.putString(KEY_STATE_PENDING_REGRANT_TREE_URI, pendingRegrantTreeUri)
        }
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
        clearPendingRestoredState()
        launchFromIntent(
            launchIntent = intent,
            isSavedStateRestore = false,
            isNewIntent = true,
            applyOrientation = true
        )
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
        val sessionId = activeQueueSessionId
        val activeUri = videoController.state.value.video?.contentUri
        val activeIdx = videoController.currentQueueIndex()
        val activePos = videoController.exoPlayer?.currentPosition?.coerceAtLeast(0L)
            ?: videoController.state.value.positionMs
        if (!sessionId.isNullOrBlank() && !activeUri.isNullOrBlank()) {
            persistQueueSessionProgressAsync(sessionId, activeIdx, activeUri, activePos)
        }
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
        metadataEnrichJob?.cancel()
        unregisterPipReceiverIfNeeded()
        if (::binding.isInitialized) {
            binding.vpPlayerView.player = null
        }
        if (::videoController.isInitialized) {
            videoController.release()
        }
        if (::app.isInitialized) {
            val sessionToRelease = acquiredSessionId ?: activeQueueSessionId ?: intent?.getStringExtra(EXTRA_QUEUE_SESSION_ID)
            acquiredSessionId = null
            if (!sessionToRelease.isNullOrBlank()) {
                val deleteIfUnused = isFinishing && !isChangingConfigurations
                app.appScope.launch {
                    app.videoRepository.releasePlaybackQueueSession(
                        sessionId = sessionToRelease,
                        deleteIfUnused = deleteIfUnused
                    )
                }
            }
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

        binding.btnVpErrorSaf.setOnClickListener {
            triggerPermissionRecoveryForCurrentVideo()
        }
        binding.btnVpErrorRetry.setOnClickListener {
            videoController.retryCurrentPlayback()
            resetAutoHideTimer()
        }
        binding.btnVpErrorPrev.setOnClickListener {
            videoController.playPreviousInQueue()
            resetAutoHideTimer()
        }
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

    private fun clearPendingRestoredState() {
        restoredVideoUri = null
        restoredQueueIndex = -1
        restoredPositionMs = -1L
        restoredSpeed = null
        restoredSubtitlesEnabled = null
        restoredManualLandscape = null
        restoredQueueSessionId = null
        restoredExternalSubUri = null
        restoredExternalSubName = null
    }

    private fun launchFromIntent(
        launchIntent: Intent,
        isSavedStateRestore: Boolean,
        isNewIntent: Boolean,
        applyOrientation: Boolean = true
    ) {
        val fallbackItem = extractVideoFromIntent(launchIntent) ?: run {
            finish()
            return
        }
        val queueSessionId = if (isNewIntent || !isSavedStateRestore) {
            launchIntent.getStringExtra(EXTRA_QUEUE_SESSION_ID)
        } else {
            restoredQueueSessionId?.takeIf { it.isNotBlank() }
                ?: launchIntent.getStringExtra(EXTRA_QUEUE_SESSION_ID)
        }
        val previousAcquired = acquiredSessionId
        if (!queueSessionId.isNullOrBlank() && queueSessionId != previousAcquired) {
            app.videoRepository.acquirePlaybackQueueSession(queueSessionId)
            acquiredSessionId = queueSessionId
        }
        activeQueueSessionId = queueSessionId
        if (!previousAcquired.isNullOrBlank() && previousAcquired != queueSessionId) {
            app.appScope.launch {
                app.videoRepository.releasePlaybackQueueSession(previousAcquired, deleteIfUnused = true)
            }
        }
        val startFromBeginning = launchIntent.getBooleanExtra(EXTRA_START_FROM_BEGINNING, false)

        val savedVideoUriSnap = if (isSavedStateRestore && !isNewIntent) restoredVideoUri else null
        val savedIndexSnap = if (isSavedStateRestore && !isNewIntent) restoredQueueIndex else -1
        val savedPosSnap = if (isSavedStateRestore && !isNewIntent) restoredPositionMs else -1L
        val savedSpeedSnap = if (isSavedStateRestore && !isNewIntent) restoredSpeed else null
        val savedSubsSnap = if (isSavedStateRestore && !isNewIntent) restoredSubtitlesEnabled else null
        val savedLandscapeSnap = if (isSavedStateRestore && !isNewIntent) restoredManualLandscape else null
        val savedExtSubUriSnap = if (isSavedStateRestore && !isNewIntent) restoredExternalSubUri else null
        val savedExtSubNameSnap = if (isSavedStateRestore && !isNewIntent) restoredExternalSubName else null
        clearPendingRestoredState()

        launchIntentJob?.cancel()
        metadataEnrichJob?.cancel()
        launchIntentJob = lifecycleScope.launch {
            val prefs = app.preferences.getSnapshot()
            seekSecondsSetting = prefs.videoSeekSeconds
            gesturesEnabledSetting = prefs.videoGesturesEnabled
            pipEnabledSetting = prefs.videoPipEnabled
            binding.btnVpPip.visibility =
                if (pipEnabledSetting && isPipSupported()) View.VISIBLE else View.GONE
            binding.vpRewindSecondsBadge.text = seekSecondsSetting.toString()
            binding.vpForwardSecondsBadge.text = seekSecondsSetting.toString()

            val sessionData = if (!queueSessionId.isNullOrBlank()) {
                app.videoRepository.resolvePlaybackQueueSession(queueSessionId)
            } else {
                null
            }
            val sessionUris = sessionData?.queueUris.orEmpty()
            val knownVideos = app.videoRepository.videos.first()
            val byUri = knownVideos.associateBy { it.contentUri }

            val targetUri = when {
                isSavedStateRestore && !isNewIntent ->
                    savedVideoUriSnap?.takeIf { it.isNotBlank() }
                        ?: sessionData?.activeVideoUri?.takeIf { it.isNotBlank() }
                        ?: fallbackItem.contentUri
                else -> fallbackItem.contentUri
            }
            val intentStartIdx = launchIntent.getIntExtra(EXTRA_START_INDEX, -1)
            val desiredIndex = when {
                isSavedStateRestore && !isNewIntent ->
                    if (savedIndexSnap >= 0) savedIndexSnap else (sessionData?.currentIndex ?: -1)
                intentStartIdx >= 0 -> intentStartIdx
                sessionData != null -> sessionData.initialIndex
                else -> -1
            }

            val overridePos = if (isSavedStateRestore && !isNewIntent) {
                savedPosSnap.takeIf { it >= 0L } ?: sessionData?.positionMs?.takeIf { it > 0L }
            } else {
                null
            }
            val effectiveSpeed = savedSpeedSnap ?: prefs.videoDefaultSpeed
            val effectiveSubs = savedSubsSnap ?: prefs.videoSubtitlesEnabled

            fun enrichItemWithHistory(base: VideoItem): VideoItem {
                val h = app.videoRepository.getCachedHistoryForVideo(base.contentUri)
                return if (h != null) {
                    base.copy(
                        lastPositionMs = h.positionMs,
                        isFavorite = h.isFavorite,
                        isCompleted = h.isCompleted,
                        lastPlayedAtMs = h.lastPlayedAtMs
                    )
                } else {
                    base
                }
            }

            val targetBaseItem = byUri[targetUri]
                ?: if (targetUri == fallbackItem.contentUri) fallbackItem else buildFallbackQueueItem(targetUri)
            val resolvedTargetItem = enrichItemWithHistory(targetBaseItem)

            if (applyOrientation) {
                if (savedLandscapeSnap != null) {
                    isManualLandscape = savedLandscapeSnap
                    setRequestedOrientationIfChanged(
                        if (savedLandscapeSnap) {
                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        } else {
                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                        }
                    )
                } else {
                    applyInitialOrientation(prefs.videoOrientationMode, resolvedTargetItem)
                }
            }
            applySubtitleScale(prefs.videoSubtitleScale)

            val queue: List<VideoItem>
            val startIndex: Int
            if (sessionUris.isNotEmpty()) {
                val resolvedList = sessionUris.map { uri ->
                    when {
                        uri == resolvedTargetItem.contentUri -> resolvedTargetItem
                        byUri[uri] != null -> enrichItemWithHistory(byUri.getValue(uri))
                        uri == fallbackItem.contentUri -> enrichItemWithHistory(fallbackItem)
                        else -> buildFallbackQueueItem(uri)
                    }
                }
                val idxAtDesired = if (
                    desiredIndex in resolvedList.indices &&
                    resolvedList[desiredIndex].contentUri == resolvedTargetItem.contentUri
                ) {
                    desiredIndex
                } else {
                    resolvedList.indexOfFirst { it.contentUri == resolvedTargetItem.contentUri }
                }
                if (idxAtDesired >= 0) {
                    queue = resolvedList
                    startIndex = idxAtDesired
                } else {
                    queue = listOf(resolvedTargetItem) + resolvedList
                    startIndex = 0
                }
            } else {
                queue = listOf(resolvedTargetItem)
                startIndex = 0
            }

            videoController.startPlayback(
                videos = queue,
                startIndex = startIndex,
                startFromBeginning = startFromBeginning,
                initialSpeed = effectiveSpeed,
                subtitlesEnabled = effectiveSubs,
                overridePositionMs = overridePos
            )
            if (!savedExtSubUriSnap.isNullOrBlank()) {
                runCatching {
                    videoController.attachExternalSubtitle(savedExtSubUriSnap.toUri(), savedExtSubNameSnap)
                }
            }
            showHudTemporarily()

            if (overridePos == null && !startFromBeginning &&
                app.videoRepository.getCachedHistoryForVideo(resolvedTargetItem.contentUri) == null &&
                byUri[resolvedTargetItem.contentUri] == null
            ) {
                val persisted = app.videoRepository.getHistoryForVideo(resolvedTargetItem.contentUri)
                if (persisted != null) {
                    videoController.applyPersistedHistory(
                        targetUri = resolvedTargetItem.contentUri,
                        positionMs = persisted.positionMs,
                        durationMs = persisted.durationMs,
                        isFavorite = persisted.isFavorite,
                        isCompleted = persisted.isCompleted,
                        allowResumeSeek = true
                    )
                }
            }

            if (knownVideos.isEmpty() && sessionUris.size > 1) {
                metadataEnrichJob = lifecycleScope.launch {
                    withTimeoutOrNull(4_000L) {
                        videoController.state.first {
                            it.isFirstFrameRendered || it.errorMessage != null || it.isEnded
                        }
                    }
                    runCatching { app.videoRepository.scanVideos(incremental = true) }
                    val refreshed = app.videoRepository.videos.first()
                    if (refreshed.isNotEmpty()) {
                        videoController.enrichQueueMetadata(refreshed.associateBy { it.contentUri })
                    }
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
                        binding.btnVpErrorSaf.glassTier = tier
                        binding.btnVpErrorRetry.glassTier = tier
                        binding.btnVpErrorPrev.glassTier = tier
                        binding.btnVpErrorNext.glassTier = tier
                        binding.btnVpErrorClose.glassTier = tier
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
                        binding.btnVpErrorSaf.refreshPersonalization()
                        binding.btnVpErrorRetry.refreshPersonalization()
                        binding.btnVpErrorPrev.refreshPersonalization()
                        binding.btnVpErrorNext.refreshPersonalization()
                        binding.btnVpErrorClose.refreshPersonalization()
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
            "${diag?.externalSubtitleName}|${state.isPlaying}|${state.isBuffering}|${state.isAwaitingFirstFrame}|" +
            "${state.isFirstFrameRendered}|${state.isEnded}|${state.errorType}|${state.errorMessage}|" +
            "${state.hasPrevious}|${state.hasNext}|${state.aspectMode}|${state.subtitleTracks.size}|${state.audioTracks.size}|" +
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
            val awaitingFirstFrame = state.isAwaitingFirstFrame && !state.isFirstFrameRendered && !state.isEnded
            binding.vpBufferingSpinner.visibility =
                if ((state.isBuffering || awaitingFirstFrame) && state.errorMessage == null) View.VISIBLE else View.GONE

            if (state.errorMessage != null) {
                binding.vpErrorCard.visibility = View.VISIBLE
                binding.vpErrorText.text = state.errorMessage
                binding.btnVpErrorSaf.visibility =
                    if (state.errorType == VideoErrorType.PERMISSION_REVOKED) View.VISIBLE else View.GONE
                binding.btnVpErrorRetry.visibility = View.VISIBLE
                binding.btnVpErrorPrev.visibility = if (state.hasPrevious) View.VISIBLE else View.GONE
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

    private fun setRequestedOrientationIfChanged(targetOrientation: Int) {
        if (requestedOrientation != targetOrientation) {
            requestedOrientation = targetOrientation
        }
    }

    private fun applyInitialOrientation(mode: VideoOrientationMode, video: VideoItem) {
        when (mode) {
            VideoOrientationMode.LANDSCAPE -> {
                isManualLandscape = true
                setRequestedOrientationIfChanged(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
            }
            VideoOrientationMode.PORTRAIT -> {
                isManualLandscape = false
                setRequestedOrientationIfChanged(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT)
            }
            VideoOrientationMode.AUTO -> {
                val isWide = video.width > video.height && video.width > 0
                isManualLandscape = isWide
                setRequestedOrientationIfChanged(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
            }
        }
    }

    private fun toggleOrientation() {
        val currentOrient = resources.configuration.orientation
        isManualLandscape = currentOrient != Configuration.ORIENTATION_LANDSCAPE
        setRequestedOrientationIfChanged(
            if (isManualLandscape) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }
        )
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

    @VisibleForTesting
    internal fun triggerPermissionRecoveryForCurrentVideo() {
        val currentVideo = videoController.state.value.video ?: return
        lifecycleScope.launch {
            val snap = app.preferences.getSnapshot()
            val origin = SafPermissionHelper.classifyVideoSourceOrigin(
                context = this@VideoPlayerActivity,
                videoUriString = currentVideo.contentUri,
                knownSafTreeUris = snap.videoSafFolderUris,
                knownFolderPath = currentVideo.folderPath,
                knownIsSafFlag = if (currentVideo.isSafSource) true else null
            )
            when (origin) {
                SafSourceOrigin.SAF_TREE -> {
                    val expectedTree = SafPermissionHelper.resolveExpectedTreeUriForVideo(
                        videoUriString = currentVideo.contentUri,
                        folderPath = currentVideo.folderPath,
                        knownSafTreeUris = snap.videoSafFolderUris
                    )
                    pendingRegrantTreeUri = expectedTree
                    val initialUri = expectedTree?.takeIf { it.isNotBlank() }?.let {
                        runCatching { it.toUri() }.getOrNull()
                    }
                    safRegrantLauncher.launch(initialUri)
                }
                SafSourceOrigin.MEDIA_STORE -> openAppDetailsSettings()
                SafSourceOrigin.UNKNOWN -> {
                    lastUnknownOriginRecoveryShownForTest = true
                    GlassDialog.builder(this@VideoPlayerActivity)
                        .setTitle("Recuperar acceso al vídeo")
                        .setMessage(
                            "No se pudo determinar automáticamente si el permiso pertenece a una carpeta SAF o a la biblioteca local. Elige cómo quieres recuperar el acceso:"
                        )
                        .setPositiveButton("Elegir carpeta SAF") { _, _ ->
                            pendingRegrantTreeUri = null
                            safRegrantLauncher.launch(null)
                        }
                        .setNeutralButton("Ajustes de la app") { _, _ ->
                            openAppDetailsSettings()
                        }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
            }
        }
    }

    private fun openAppDetailsSettings() {
        val opened = runCatching {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", packageName, null)
                }
            )
        }.isSuccess
        if (!opened) {
            Snackbar.make(
                binding.root,
                "Abre los Ajustes de la aplicación y concede permiso de acceso a Vídeos.",
                Snackbar.LENGTH_LONG
            ).show()
        }
    }

    private fun buildFallbackQueueItem(uri: String): VideoItem {
        val hist = app.videoRepository.getCachedHistoryForVideo(uri)
        val parsedLastSegment = runCatching { uri.toUri().lastPathSegment }.getOrNull()
        val display = parsedLastSegment
            ?.substringAfterLast('/')
            ?.substringAfterLast(':')
            ?.takeIf { it.isNotBlank() }
            ?: "Vídeo"
        val cleanTitle = hist?.title?.takeIf { it.isNotBlank() }
            ?: display.substringBeforeLast('.').ifBlank { display }
        val knownVideoSafUris = app.preferences.getInitialSnapshotBlocking().videoSafFolderUris
        val origin = SafPermissionHelper.classifyVideoSourceOrigin(
            context = this,
            videoUriString = uri,
            knownSafTreeUris = knownVideoSafUris
        )
        val resolvedTree = if (origin == SafSourceOrigin.SAF_TREE) {
            SafPermissionHelper.resolveExpectedTreeUriForVideo(
                videoUriString = uri,
                folderPath = null,
                knownSafTreeUris = knownVideoSafUris
            )
        } else {
            null
        }
        return VideoItem(
            id = uri.hashCode().toLong(),
            contentUri = uri,
            title = cleanTitle,
            displayName = display,
            durationMs = hist?.durationMs ?: 0L,
            sizeBytes = 0L,
            width = 0,
            height = 0,
            mimeType = "",
            folderPath = resolvedTree ?: "",
            folderName = if (origin == SafSourceOrigin.SAF_TREE) "SAF" else "",
            dateAddedSec = 0L,
            isSafSource = origin == SafSourceOrigin.SAF_TREE,
            lastPositionMs = hist?.positionMs ?: 0L,
            isFavorite = hist?.isFavorite ?: false,
            isCompleted = hist?.isCompleted ?: false,
            lastPlayedAtMs = hist?.lastPlayedAtMs ?: 0L
        )
    }

    private fun ArtworkBinderDp(dp: Int): Int =
        (dp * resources.displayMetrics.density).toInt()

    companion object {
        private const val ACTION_PIP_TOGGLE_PLAY = "com.example.action.VIDEO_PIP_TOGGLE_PLAY"
        private const val KEY_STATE_VIDEO_URI = "state_video_uri"
        private const val KEY_STATE_CURRENT_INDEX = "state_current_index"
        private const val KEY_STATE_POSITION_MS = "state_position_ms"
        private const val KEY_STATE_SPEED = "state_speed"
        private const val KEY_STATE_SUBTITLES_ENABLED = "state_subtitles_enabled"
        private const val KEY_STATE_ASPECT_ORDINAL = "state_aspect_ordinal"
        private const val KEY_STATE_TOUCH_LOCKED = "state_touch_locked"
        private const val KEY_STATE_MANUAL_LANDSCAPE = "state_manual_landscape"
        private const val KEY_STATE_QUEUE_SESSION_ID = "state_queue_session_id"
        private const val KEY_STATE_EXTERNAL_SUB_URI = "state_external_sub_uri"
        private const val KEY_STATE_EXTERNAL_SUB_NAME = "state_external_sub_name"
        private const val KEY_STATE_PENDING_REGRANT_TREE_URI = "state_pending_regrant_tree_uri"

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
        const val EXTRA_QUEUE_SESSION_ID = "extra_queue_session_id"
        const val EXTRA_START_INDEX = "extra_start_index"

        fun createIntent(
            context: Context,
            video: VideoItem,
            startFromBeginning: Boolean = false,
            queueSessionId: String? = null,
            startIndex: Int = -1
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
                if (!queueSessionId.isNullOrBlank()) {
                    putExtra(EXTRA_QUEUE_SESSION_ID, queueSessionId)
                }
                if (startIndex >= 0) {
                    putExtra(EXTRA_START_INDEX, startIndex)
                }
            }
        }
    }
}
