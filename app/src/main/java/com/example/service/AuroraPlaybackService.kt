package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes as Media3AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.example.AuroraApplication
import com.example.MainActivity
import com.example.R
import com.example.domain.model.AuroraAccentStyle
import com.example.domain.model.AuroraRepeatMode
import com.example.domain.model.GamingProfile
import com.example.domain.model.InterruptionPolicy
import com.example.gaming.AuroraEngineMode
import com.example.playback.StereoBalanceAudioProcessor
import com.example.preferences.AuroraPrefsSnapshot
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class AuroraPlaybackService : MediaSessionService() {

    companion object {
        const val CHANNEL_ID = "aurora_playback_channel"
        const val NOTIFICATION_ID = 1001
        const val CMD_SET_INTERRUPTION_POLICY = "aurora.cmd.SET_INTERRUPTION_POLICY"
        const val ARG_POLICY = "policy"
        const val CMD_SET_BALANCE = "aurora.cmd.SET_BALANCE"
        const val ARG_BALANCE = "balance"
        const val CMD_SET_SKIP_SILENCE = "aurora.cmd.SET_SKIP_SILENCE"
        const val ARG_SKIP_SILENCE = "skip_silence"
        const val CMD_TOGGLE_FAVORITE = "aurora.cmd.TOGGLE_FAVORITE"
        const val CMD_TOGGLE_GAMING = "aurora.cmd.TOGGLE_GAMING"
        const val CMD_STOP_PLAYBACK = "aurora.cmd.STOP_PLAYBACK"

        @Volatile
        private var activeInstanceRef: java.lang.ref.WeakReference<AuroraPlaybackService>? = null

        fun getActiveInstance(): AuroraPlaybackService? = activeInstanceRef?.get()
    }

    private val stereoBalanceProcessor = StereoBalanceAudioProcessor()

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var exoPlayer: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var playerListener: Player.Listener? = null
    private lateinit var audioManager: AudioManager
    private var focusRequest: AudioFocusRequest? = null

    private var interruptionPolicy: InterruptionPolicy = InterruptionPolicy.DUCK_VOLUME
    private var pausedByTransientFocusLoss: Boolean = false
    private var playPendingDelayedFocusGain: Boolean = false
    private var duckedVolume: Boolean = false
    private var userDesiredVolume: Float = 1f
    private var delayedStopJob: Job? = null
    private var periodicPersistJob: Job? = null
    private var latestFavoriteUris: Set<String> = emptySet()
    private var cachedFallbackArtwork: Bitmap? = null
    private var cachedFallbackAccent: AuroraAccentStyle? = null
    private var currentAccentStyle: AuroraAccentStyle = AuroraAccentStyle.CYAN

    private fun shouldRespondToFocusLoss(player: Player): Boolean {
        return player.isPlaying ||
            (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
    }

    private val afChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        val player = exoPlayer ?: return@OnAudioFocusChangeListener
        val app = application as AuroraApplication
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                pausedByTransientFocusLoss = false
                playPendingDelayedFocusGain = false
                duckedVolume = false
                player.pause()
                delayedStopJob?.cancel()
                delayedStopJob = serviceScope.launch {
                    delay(30_000L)
                    if (!player.isPlaying) {
                        abandonAudioFocus()
                    }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                delayedStopJob?.cancel()
                val active = shouldRespondToFocusLoss(player)
                when (interruptionPolicy) {
                    InterruptionPolicy.DUCK_VOLUME -> {
                        if (active) {
                            duckedVolume = true
                            player.volume = (userDesiredVolume * 0.22f).coerceIn(0.05f, 1f)
                        }
                    }
                    InterruptionPolicy.PAUSE_AND_RESUME -> {
                        if (active) {
                            pausedByTransientFocusLoss = true
                            player.pause()
                        }
                    }
                    InterruptionPolicy.PAUSE_MANUAL_RESUME -> {
                        pausedByTransientFocusLoss = false
                        if (active) {
                            player.pause()
                        }
                    }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (shouldRespondToFocusLoss(player)) {
                    if (interruptionPolicy == InterruptionPolicy.PAUSE_MANUAL_RESUME) {
                        pausedByTransientFocusLoss = false
                        player.pause()
                    } else {
                        duckedVolume = true
                        player.volume = (userDesiredVolume * 0.25f).coerceIn(0.05f, 1f)
                    }
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                delayedStopJob?.cancel()
                if (duckedVolume) {
                    duckedVolume = false
                    player.volume = userDesiredVolume
                }
                val shouldResume = playPendingDelayedFocusGain ||
                    (pausedByTransientFocusLoss && interruptionPolicy == InterruptionPolicy.PAUSE_AND_RESUME)
                if (shouldResume) {
                    playPendingDelayedFocusGain = false
                    pausedByTransientFocusLoss = false
                    app.mediaCoordinator.onMusicPlaybackStarting()
                    player.play()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeInstanceRef = java.lang.ref.WeakReference(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        ensureNotificationChannel()

        val app = application as AuroraApplication

        // Ultra-light buffer tuning for local files (caps memory allocation on 2 GB RAM devices)
        val isLowRam = com.example.core.DeviceTierHelper.inspect(this).recommendedUltraLight
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 10_000,
                /* maxBufferMs = */ 20_000,
                /* bufferForPlaybackMs = */ 500,
                /* bufferForPlaybackAfterRebufferMs = */ 1_000
            )
            .setTargetBufferBytes(if (isLowRam) 2 * 1024 * 1024 else 4 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        val media3Attrs = Media3AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(stereoBalanceProcessor))
                    .build()
            }
        }

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(media3Attrs, /* handleAudioFocus = */ false)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()

        exoPlayer = player

        val focusAwarePlayer = object : ForwardingPlayer(player) {
            override fun play() {
                delayedStopJob?.cancel()
                if (requestAudioFocus()) {
                    playPendingDelayedFocusGain = false
                    if (duckedVolume) {
                        duckedVolume = false
                        super.setVolume(userDesiredVolume)
                    }
                    app.mediaCoordinator.onMusicPlaybackStarting()
                    super.play()
                }
            }

            override fun pause() {
                playPendingDelayedFocusGain = false
                pausedByTransientFocusLoss = false
                super.pause()
            }

            override fun setPlayWhenReady(playWhenReady: Boolean) {
                if (playWhenReady) {
                    delayedStopJob?.cancel()
                    if (requestAudioFocus()) {
                        playPendingDelayedFocusGain = false
                        if (duckedVolume) {
                            duckedVolume = false
                            super.setVolume(userDesiredVolume)
                        }
                        app.mediaCoordinator.onMusicPlaybackStarting()
                        super.setPlayWhenReady(true)
                    }
                } else {
                    playPendingDelayedFocusGain = false
                    pausedByTransientFocusLoss = false
                    super.setPlayWhenReady(false)
                }
            }

            override fun setVolume(volume: Float) {
                userDesiredVolume = volume.coerceIn(0f, 1f)
                if (!duckedVolume) {
                    super.setVolume(userDesiredVolume)
                }
            }
        }

        val listener = object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (audioSessionId > 0) {
                    val isExtreme = app.gamingEngine.engineSpec.value.mode == AuroraEngineMode.GAMING_EXTREME
                    val eq = app.equalizerManager.state.value
                    app.equalizerManager.attachToAudioSession(
                        audioSessionId,
                        if (isExtreme) eq.copy(enabled = false) else eq
                    )
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                refreshNotificationActions(app)
                persistCurrentPlaybackAsync(app, player)
                pushWidgetUpdateAsync(app, isConnected = true, isStopped = false)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                refreshNotificationActions(app)
                if (isPlaying) {
                    app.mediaCoordinator.onMusicPlaybackStarting()
                    startPeriodicPositionPersist(app, player)
                } else {
                    periodicPersistJob?.cancel()
                    periodicPersistJob = null
                    persistCurrentPlaybackAsync(app, player)
                }
                pushWidgetUpdateAsync(app, isConnected = true, isStopped = false)
            }

            override fun onPlayerError(error: PlaybackException) {
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                }
            }
        }
        playerListener = listener
        player.addListener(listener)

        val notificationProvider = AuroraMediaNotificationProvider(this)
        setMediaNotificationProvider(notificationProvider)

        val sessionIntent = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_NOW_PLAYING
            putExtra(MainActivity.EXTRA_OPEN_NOW_PLAYING, true)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            sessionIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notifArtPx = if (isLowRam) 224 else 320
        val gamingAwareBitmapLoader = object : BitmapLoader {
            override fun supportsMimeType(mimeType: String): Boolean {
                return mimeType.startsWith("image/")
            }

            override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> {
                if (app.gamingEngine.engineSpec.value.mode == AuroraEngineMode.GAMING_EXTREME) {
                    return Futures.immediateFailedFuture(IllegalStateException("Artwork skipped in Gaming Extreme"))
                }
                val future = SettableFuture.create<Bitmap>()
                serviceScope.launch(Dispatchers.IO) {
                    val decoded = decodeSampledNotificationBitmap(data, targetPx = notifArtPx, preferRgb565 = isLowRam)
                    if (decoded != null) {
                        future.set(decoded)
                    } else {
                        future.setException(IllegalStateException("Unable to decode artwork bytes"))
                    }
                }
                return future
            }

            override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
                if (app.gamingEngine.engineSpec.value.mode == AuroraEngineMode.GAMING_EXTREME) {
                    return Futures.immediateFailedFuture(IllegalStateException("Artwork skipped in Gaming Extreme"))
                }
                val future = SettableFuture.create<Bitmap>()
                val trackId = player.currentMediaItem?.mediaId ?: uri.toString()
                serviceScope.launch {
                    val bitmap = app.artworkCache.loadThumbnail(
                        trackUri = trackId,
                        albumArtUri = uri.toString(),
                        targetPx = notifArtPx
                    )
                    if (bitmap != null) {
                        future.set(bitmap)
                    } else {
                        future.setException(IllegalStateException("Artwork unavailable"))
                    }
                }
                return future
            }
        }

        mediaSession = MediaSession.Builder(this, focusAwarePlayer)
            .setSessionActivity(pendingIntent)
            .setCallback(AuroraSessionCallback())
            .setBitmapLoader(gamingAwareBitmapLoader)
            .build()
            .also { session ->
                session.setCustomLayout(buildCustomLayout(app))
            }

        serviceScope.launch {
            val prefs = app.preferences.getSnapshot()
            val isExtreme = prefs.gamingProfile == GamingProfile.EXTREME
            interruptionPolicy = prefs.interruptionPolicy
            currentAccentStyle = prefs.accentStyle
            userDesiredVolume = prefs.playerVolume
            player.volume = userDesiredVolume
            player.setPlaybackSpeed(prefs.audioPlaybackSpeed)
            player.shuffleModeEnabled = prefs.shuffleEnabled
            player.repeatMode = when (prefs.repeatMode) {
                AuroraRepeatMode.OFF -> Player.REPEAT_MODE_OFF
                AuroraRepeatMode.ONE -> Player.REPEAT_MODE_ONE
                AuroraRepeatMode.ALL -> Player.REPEAT_MODE_ALL
            }
            applyEngineModeToAudioPipeline(isExtreme = isExtreme, app = app, prefs = prefs, forceAttachEq = true)
            refreshNotificationActions(app)
        }

        // Keep notification action icons reactive to favorites (including initial state), accent & gaming mode
        serviceScope.launch {
            var isFirstEmission = true
            app.musicRepository.favoriteUris
                .distinctUntilChanged()
                .collect { favs ->
                    latestFavoriteUris = favs
                    refreshNotificationActions(
                        app = app,
                        forceNotificationRebuild = !isFirstEmission
                    )
                    isFirstEmission = false
                }
        }
        serviceScope.launch {
            app.preferences.prefsFlow
                .map { it.accentStyle }
                .distinctUntilChanged()
                .drop(1)
                .collect { accent ->
                    currentAccentStyle = accent
                    cachedFallbackArtwork?.takeIf { !it.isRecycled }?.recycle()
                    cachedFallbackArtwork = null
                    cachedFallbackAccent = null
                    refreshNotificationActions(app, forceNotificationRebuild = true)
                }
        }
        serviceScope.launch {
            app.gamingEngine.engineSpec
                .map { it.mode }
                .distinctUntilChanged()
                .drop(1)
                .collect { mode ->
                    val isExtreme = mode == AuroraEngineMode.GAMING_EXTREME
                    val snap = app.preferences.getSnapshot()
                    applyEngineModeToAudioPipeline(isExtreme = isExtreme, app = app, prefs = snap, forceAttachEq = false)
                    if (isExtreme) {
                        app.artworkCache.clearAll()
                        cachedFallbackArtwork?.takeIf { !it.isRecycled }?.recycle()
                        cachedFallbackArtwork = null
                        cachedFallbackAccent = null
                    }
                    refreshNotificationActions(app, forceNotificationRebuild = true)
                    pushWidgetUpdateAsync(app, isConnected = true, isStopped = exoPlayer?.mediaItemCount == 0)
                }
        }
        serviceScope.launch {
            app.preferences.prefsFlow
                .map { Triple(it.themePreset, it.widgetsShowArtwork, it.widgetsCompactProgress) }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    pushWidgetUpdateAsync(app, isConnected = true, isStopped = exoPlayer?.mediaItemCount == 0)
                }
        }
    }

    private fun applyEngineModeToAudioPipeline(
        isExtreme: Boolean,
        app: AuroraApplication,
        prefs: AuroraPrefsSnapshot,
        forceAttachEq: Boolean
    ) {
        val player = exoPlayer
        stereoBalanceProcessor.setForcedBypass(isExtreme)
        stereoBalanceProcessor.setBalance(if (isExtreme) 0f else prefs.eqBalance)
        player?.skipSilenceEnabled = prefs.skipSilenceEnabled && !isExtreme

        val targetEq = app.equalizerManager.state.value.copy(
            enabled = prefs.eqEnabled && !isExtreme,
            activePresetId = prefs.eqPresetId,
            bandLevelsMb = prefs.eqBandLevelsMb,
            bassBoostStrength = prefs.eqBassStrength,
            virtualizerStrength = prefs.eqVirtualizerStrength,
            balance = prefs.eqBalance
        )
        val audioSessionId = player?.audioSessionId ?: 0
        if (forceAttachEq && audioSessionId > 0) {
            app.equalizerManager.attachToAudioSession(audioSessionId, targetEq)
        } else {
            app.equalizerManager.applyConfig(targetEq)
        }
    }

    private fun startPeriodicPositionPersist(app: AuroraApplication, player: Player) {
        periodicPersistJob?.cancel()
        periodicPersistJob = serviceScope.launch {
            while (isActive) {
                delay(15_000L)
                if (player.isPlaying) {
                    persistCurrentPlaybackAsync(app, player)
                } else {
                    break
                }
            }
        }
    }

    private fun persistCurrentPlaybackAsync(app: AuroraApplication, player: Player) {
        val item = player.currentMediaItem ?: return
        val uri = item.mediaId.takeIf { it.isNotBlank() } ?: return
        val pos = player.currentPosition.coerceAtLeast(0L)
        val meta = item.mediaMetadata
        val title = meta.title?.toString()
        val artist = meta.artist?.toString()
        val album = meta.albumTitle?.toString()
        val artworkUri = meta.artworkUri?.toString()
        app.appScope.launch {
            runCatching {
                app.preferences.saveLastPlayback(
                    uri = uri,
                    positionMs = pos,
                    title = title,
                    artist = artist,
                    album = album,
                    artworkUri = artworkUri
                )
            }
        }
    }

    private fun buildCustomLayout(app: AuroraApplication): List<CommandButton> {
        val currentMediaId = exoPlayer?.currentMediaItem?.mediaId
        val isFav = currentMediaId != null && currentMediaId in latestFavoriteUris

        val favButton = CommandButton.Builder()
            .setSessionCommand(SessionCommand(CMD_TOGGLE_FAVORITE, Bundle.EMPTY))
            .setIconResId(if (isFav) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
            .setDisplayName(getString(if (isFav) R.string.notif_action_unfavorite else R.string.notif_action_favorite))
            .build()

        val stopButton = CommandButton.Builder()
            .setSessionCommand(SessionCommand(CMD_STOP_PLAYBACK, Bundle.EMPTY))
            .setIconResId(R.drawable.ic_close)
            .setDisplayName(getString(R.string.notif_action_stop))
            .build()

        // 3 transport controls (Prev, Play/Pause, Next) + 2 custom buttons = 5 actions (MediaStyle cap)
        return listOf(favButton, stopButton)
    }

    private fun refreshNotificationActions(
        app: AuroraApplication,
        forceNotificationRebuild: Boolean = false
    ) {
        val session = mediaSession ?: return
        session.setCustomLayout(buildCustomLayout(app))
        if (forceNotificationRebuild && session.player.mediaItemCount > 0) {
            val ongoing = session.player.playWhenReady || session.player.isPlaying
            runCatching { onUpdateNotification(session, ongoing) }
        }
    }

    private fun isOwnAppController(controller: MediaSession.ControllerInfo): Boolean {
        return controller.packageName == packageName || controller.uid == android.os.Process.myUid()
    }

    private fun isTrustedController(session: MediaSession, controller: MediaSession.ControllerInfo): Boolean {
        return isOwnAppController(controller) || session.isMediaNotificationController(controller)
    }

    private inner class AuroraSessionCallback : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val builder = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
            if (isTrustedController(session, controller)) {
                builder
                    .add(SessionCommand(CMD_TOGGLE_FAVORITE, Bundle.EMPTY))
                    .add(SessionCommand(CMD_TOGGLE_GAMING, Bundle.EMPTY))
                    .add(SessionCommand(CMD_STOP_PLAYBACK, Bundle.EMPTY))
            }
            if (isOwnAppController(controller)) {
                builder
                    .add(SessionCommand(CMD_SET_INTERRUPTION_POLICY, Bundle.EMPTY))
                    .add(SessionCommand(CMD_SET_BALANCE, Bundle.EMPTY))
                    .add(SessionCommand(CMD_SET_SKIP_SILENCE, Bundle.EMPTY))
            }
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(builder.build())
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            val app = application as AuroraApplication
            val action = customCommand.customAction
            val requiresOwnApp = action == CMD_SET_INTERRUPTION_POLICY ||
                action == CMD_SET_BALANCE ||
                action == CMD_SET_SKIP_SILENCE
            if (requiresOwnApp && !isOwnAppController(controller)) {
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
            }
            if (!isTrustedController(session, controller)) {
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
            }

            when (action) {
                CMD_SET_INTERRUPTION_POLICY -> {
                    val policyName = args.getString(ARG_POLICY)
                    policyName?.let {
                        runCatching { InterruptionPolicy.valueOf(it) }.getOrNull()?.let { policy ->
                            if (interruptionPolicy != policy) {
                                interruptionPolicy = policy
                                focusRequest = null
                            }
                        }
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                CMD_SET_BALANCE -> {
                    val balance = args.getFloat(ARG_BALANCE, 0f)
                    val isExtreme = app.gamingEngine.engineSpec.value.mode == AuroraEngineMode.GAMING_EXTREME
                    stereoBalanceProcessor.setForcedBypass(isExtreme)
                    stereoBalanceProcessor.setBalance(if (isExtreme) 0f else balance)
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                CMD_SET_SKIP_SILENCE -> {
                    val enabled = args.getBoolean(ARG_SKIP_SILENCE, false)
                    val isExtreme = app.gamingEngine.engineSpec.value.mode == AuroraEngineMode.GAMING_EXTREME
                    exoPlayer?.skipSilenceEnabled = enabled && !isExtreme
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                CMD_TOGGLE_FAVORITE -> {
                    val uri = exoPlayer?.currentMediaItem?.mediaId
                    if (uri != null) {
                        serviceScope.launch(Dispatchers.IO) {
                            app.musicRepository.toggleFavorite(uri)
                        }
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                CMD_TOGGLE_GAMING -> {
                    serviceScope.launch {
                        val nextProfile = if (app.gamingEngine.engineSpec.value.mode == AuroraEngineMode.GAMING_EXTREME) {
                            GamingProfile.OFF
                        } else {
                            GamingProfile.EXTREME
                        }
                        app.gamingModeController.applyProfile(nextProfile)
                        app.gamingEngine.syncFromProfile(nextProfile)
                        app.preferences.setGamingProfile(nextProfile)
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                CMD_STOP_PLAYBACK -> {
                    delayedStopJob?.cancel()
                    periodicPersistJob?.cancel()
                    periodicPersistJob = null
                    exoPlayer?.let { player ->
                        persistCurrentPlaybackAsync(app, player)
                        pausedByTransientFocusLoss = false
                        playPendingDelayedFocusGain = false
                        duckedVolume = false
                        player.playWhenReady = false
                        player.pause()
                    }
                    abandonAudioFocus()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val app = application as AuroraApplication
            val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            serviceScope.launch(Dispatchers.IO) {
                val snapshot = app.preferences.getSnapshot()
                val uri = snapshot.lastTrackUri
                if (uri != null) {
                    val metaBuilder = MediaMetadata.Builder()
                    snapshot.lastTrackTitle?.let { metaBuilder.setTitle(it) }
                    snapshot.lastTrackArtist?.let { metaBuilder.setArtist(it) }
                    snapshot.lastTrackAlbum?.let { metaBuilder.setAlbumTitle(it) }
                    app.musicRepository.tracks.firstOrNull()
                        ?.firstOrNull { it.contentUri == uri }
                        ?.durationMs
                        ?.takeIf { it > 0L }
                        ?.let { metaBuilder.setDurationMs(it) }
                    val artUriStr = snapshot.lastTrackArtworkUri ?: uri
                    runCatching { Uri.parse(artUriStr) }.getOrNull()?.let { metaBuilder.setArtworkUri(it) }

                    val item = MediaItem.Builder()
                        .setMediaId(uri)
                        .setUri(uri)
                        .setMediaMetadata(metaBuilder.build())
                        .build()
                    future.set(
                        MediaSession.MediaItemsWithStartPosition(
                            listOf(item),
                            0,
                            snapshot.lastPositionMs
                        )
                    )
                } else {
                    future.set(
                        MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0L)
                    )
                }
            }
            return future
        }
    }

    private fun requestAudioFocus(): Boolean {
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAcceptsDelayedFocusGain(true)
                .setWillPauseWhenDucked(interruptionPolicy == InterruptionPolicy.PAUSE_MANUAL_RESUME)
                .setOnAudioFocusChangeListener(afChangeListener)
                .build()
                .also { focusRequest = it }
            audioManager.requestAudioFocus(req).also { r ->
                playPendingDelayedFocusGain = r == AudioManager.AUDIOFOCUS_REQUEST_DELAYED
            }
        } else {
            playPendingDelayedFocusGain = false
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                afChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonAudioFocus() {
        playPendingDelayedFocusGain = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(afChangeListener)
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = getString(R.string.notification_channel_desc)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    /**
     * Real Android Media3 system notification provider inspired by iOS 26 Liquid Glass:
     * preserves authentic MediaSession token, lockscreen controls, Bluetooth AVRCP & resumption,
     * while enriching colorized palette, public lockscreen visibility, compact transport controls,
     * engine mode badge, and lightweight AURORA artwork fallback.
     */
    private inner class AuroraMediaNotificationProvider(
        context: Context
    ) : MediaNotification.Provider {

        private val delegate = DefaultMediaNotificationProvider.Builder(context)
            .setNotificationId(NOTIFICATION_ID)
            .setChannelId(CHANNEL_ID)
            .setChannelName(R.string.notification_channel_name)
            .build().apply {
                setSmallIcon(R.drawable.ic_music_note)
            }

        override fun createNotification(
            mediaSession: MediaSession,
            customLayout: ImmutableList<CommandButton>,
            actionFactory: MediaNotification.ActionFactory,
            onNotificationChangedCallback: MediaNotification.Provider.Callback
        ): MediaNotification {
            val wrappedCallback = MediaNotification.Provider.Callback { updated ->
                onNotificationChangedCallback.onNotificationChanged(
                    enhanceMediaNotification(mediaSession, updated)
                )
            }
            val base = delegate.createNotification(mediaSession, customLayout, actionFactory, wrappedCallback)
            return enhanceMediaNotification(mediaSession, base)
        }

        override fun handleCustomCommand(
            session: MediaSession,
            action: String,
            extras: Bundle
        ): Boolean {
            return delegate.handleCustomCommand(session, action, extras)
        }
    }

    private fun enhanceMediaNotification(
        mediaSession: MediaSession,
        base: MediaNotification
    ): MediaNotification {
        val app = application as AuroraApplication
        val mode = app.gamingEngine.engineSpec.value.mode
        val allowArtwork = app.gamingEngine.engineSpec.value.artworkAllowed
        val baseNotif = base.notification

        val modeBadge = when (mode) {
            AuroraEngineMode.PREMIUM_MODE -> "AURORA · Liquid Glass"
            AuroraEngineMode.GAMING_BALANCED -> "AURORA · Equilibrado"
            AuroraEngineMode.GAMING_EXTREME -> "AURORA · Gaming"
        }

        val accentSurfaceColor = when (mode) {
            AuroraEngineMode.GAMING_EXTREME -> Color.rgb(12, 16, 26)
            else -> when (currentAccentStyle) {
                AuroraAccentStyle.CYAN -> ContextCompat.getColor(this, R.color.aurora_deep_graphite)
                AuroraAccentStyle.EMERALD -> ContextCompat.getColor(this, R.color.aurora_emerald_deep)
                AuroraAccentStyle.VIOLET -> ContextCompat.getColor(this, R.color.aurora_violet_deep)
                AuroraAccentStyle.CORAL -> ContextCompat.getColor(this, R.color.aurora_coral_deep)
                AuroraAccentStyle.GOLD -> ContextCompat.getColor(this, R.color.aurora_gold_deep)
            }
        }

        val currentTitle = mediaSession.player.mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() }
        val currentArtist = mediaSession.player.mediaMetadata.artist?.toString()?.takeIf { it.isNotBlank() }

        val builder = NotificationCompat.Builder(this, baseNotif)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setColor(accentSurfaceColor)
            .setColorized(true)
            .setSubText(modeBadge)
            .setShowWhen(false)
            .setOngoing(mediaSession.player.isPlaying)

        if (currentTitle == null && baseNotif.extras.getCharSequence(NotificationCompat.EXTRA_TITLE).isNullOrBlank()) {
            builder.setContentTitle(getString(R.string.notif_fallback_title))
        }
        if (currentArtist == null && baseNotif.extras.getCharSequence(NotificationCompat.EXTRA_TEXT).isNullOrBlank()) {
            builder.setContentText(getString(R.string.notif_fallback_artist))
        }

        if (allowArtwork) {
            val hasLargeIcon = baseNotif.getLargeIcon() != null
            if (!hasLargeIcon) {
                getOrDecodeFallbackNotificationArtwork()?.let { fallback ->
                    if (!fallback.isRecycled) {
                        builder.setLargeIcon(fallback)
                    }
                }
            }
        } else {
            builder.setLargeIcon(null as Bitmap?)
        }

        return MediaNotification(base.notificationId, builder.build())
    }

    private fun getOrDecodeFallbackNotificationArtwork(): Bitmap? {
        val activeAccent = currentAccentStyle
        cachedFallbackArtwork?.takeIf { !it.isRecycled && cachedFallbackAccent == activeAccent }?.let {
            return it
        }
        cachedFallbackArtwork?.takeIf { !it.isRecycled }?.recycle()
        cachedFallbackArtwork = null

        val size = 192
        val (topTint, bottomTint, ringTint) = when (activeAccent) {
            AuroraAccentStyle.CYAN -> Triple(Color.rgb(16, 46, 74), Color.rgb(9, 14, 24), Color.rgb(56, 189, 248))
            AuroraAccentStyle.EMERALD -> Triple(Color.rgb(13, 46, 38), Color.rgb(8, 15, 20), Color.rgb(16, 185, 129))
            AuroraAccentStyle.VIOLET -> Triple(Color.rgb(34, 24, 68), Color.rgb(10, 12, 24), Color.rgb(167, 139, 250))
            AuroraAccentStyle.CORAL -> Triple(Color.rgb(54, 18, 34), Color.rgb(12, 11, 20), Color.rgb(251, 113, 133))
            AuroraAccentStyle.GOLD -> Triple(Color.rgb(52, 36, 14), Color.rgb(12, 13, 20), Color.rgb(251, 191, 36))
        }

        val bitmap = runCatching {
            Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565).also { bmp ->
                val canvas = Canvas(bmp)
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        0f, 0f, size.toFloat(), size.toFloat(),
                        topTint,
                        bottomTint,
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bgPaint)

                val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 3f
                    color = Color.argb(96, Color.red(ringTint), Color.green(ringTint), Color.blue(ringTint))
                }
                canvas.drawCircle(size / 2f, size / 2f, size * 0.34f, haloPaint)

                ContextCompat.getDrawable(this, R.drawable.ic_music_note)?.mutate()?.let { noteDrawable ->
                    val glyphHalf = (size * 0.21f).toInt()
                    val cx = size / 2
                    val cy = size / 2
                    noteDrawable.setTint(ringTint)
                    noteDrawable.setBounds(cx - glyphHalf, cy - glyphHalf, cx + glyphHalf, cy + glyphHalf)
                    noteDrawable.draw(canvas)
                }
            }
        }.getOrNull() ?: return null

        cachedFallbackArtwork = bitmap
        cachedFallbackAccent = activeAccent
        return bitmap
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == com.example.widget.AuroraWidgetDispatcher.ACTION_PLAY_PAUSE ||
            action == com.example.widget.AuroraWidgetDispatcher.ACTION_PREV ||
            action == com.example.widget.AuroraWidgetDispatcher.ACTION_NEXT
        ) {
            handleWidgetCommand(action)
        }
        return super.onStartCommand(intent, flags, startId)
    }

    fun handleWidgetCommand(action: String) {
        val app = application as AuroraApplication
        val player = exoPlayer ?: return
        when (action) {
            com.example.widget.AuroraWidgetDispatcher.ACTION_PLAY_PAUSE -> {
                if (player.isPlaying) {
                    player.pause()
                } else if (player.mediaItemCount > 0) {
                    if (requestAudioFocus()) {
                        app.mediaCoordinator.onMusicPlaybackStarting()
                        player.prepare()
                        player.play()
                    }
                } else {
                    // Cold-start widget tap: restore last track from DataStore if available
                    serviceScope.launch(Dispatchers.IO) {
                        val snap = app.preferences.getSnapshot()
                        val lastUri = snap.lastTrackUri
                        if (!lastUri.isNullOrBlank()) {
                            val meta = MediaMetadata.Builder()
                                .setTitle(snap.lastTrackTitle)
                                .setArtist(snap.lastTrackArtist)
                                .setAlbumTitle(snap.lastTrackAlbum)
                                .build()
                            val item = MediaItem.Builder()
                                .setMediaId(lastUri)
                                .setUri(lastUri)
                                .setMediaMetadata(meta)
                                .build()
                            serviceScope.launch(Dispatchers.Main.immediate) {
                                player.setMediaItem(item, snap.lastPositionMs.coerceAtLeast(0L))
                                player.prepare()
                                if (requestAudioFocus()) {
                                    app.mediaCoordinator.onMusicPlaybackStarting()
                                    player.play()
                                }
                            }
                        } else {
                            pushWidgetUpdateAsync(app, isConnected = false, isStopped = true)
                        }
                    }
                }
            }
            com.example.widget.AuroraWidgetDispatcher.ACTION_NEXT -> {
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                }
            }
            com.example.widget.AuroraWidgetDispatcher.ACTION_PREV -> {
                if (player.currentPosition > 3_000L) {
                    player.seekTo(0L)
                } else if (player.hasPreviousMediaItem()) {
                    player.seekToPreviousMediaItem()
                    player.prepare()
                }
            }
        }
        pushWidgetUpdateAsync(app, isConnected = true, isStopped = player.mediaItemCount == 0)
    }

    private fun pushWidgetUpdateAsync(
        app: AuroraApplication,
        isConnected: Boolean,
        isStopped: Boolean
    ) {
        if (!com.example.widget.AuroraWidgetDispatcher.hasAnyWidgets(this)) return
        val player = exoPlayer
        val item = player?.currentMediaItem
        val meta = item?.mediaMetadata
        val isPlaying = player?.isPlaying == true
        val posMs = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
        val durMs = player?.duration?.takeIf { it > 0L } ?: 0L
        val trackUri = item?.mediaId
        val artUri = meta?.artworkUri?.toString()
        val isExtreme = app.gamingEngine.engineSpec.value.mode == AuroraEngineMode.GAMING_EXTREME

        serviceScope.launch {
            val snap = app.preferences.getSnapshot()
            val state = com.example.widget.AuroraWidgetState(
                trackUri = trackUri ?: snap.lastTrackUri,
                title = meta?.title?.toString() ?: snap.lastTrackTitle,
                artist = meta?.artist?.toString() ?: snap.lastTrackArtist,
                album = meta?.albumTitle?.toString() ?: snap.lastTrackAlbum,
                artworkUri = artUri ?: snap.lastTrackArtworkUri,
                isPlaying = isPlaying,
                positionMs = posMs,
                durationMs = durMs,
                isSessionConnected = isConnected,
                isStopped = isStopped || (trackUri == null && snap.lastTrackUri == null),
                showArtwork = snap.widgetsShowArtwork,
                showProgress = snap.widgetsCompactProgress,
                isGamingExtreme = isExtreme,
                themePreset = snap.themePreset
            )
            val artBmp = if (state.showArtwork && !isExtreme && !state.trackUri.isNullOrBlank()) {
                app.artworkCache.peekCachedBitmap(state.trackUri, state.artworkUri)
                    ?: app.artworkCache.loadThumbnail(
                        trackUri = state.trackUri,
                        albumArtUri = state.artworkUri,
                        targetPx = com.example.widget.AuroraWidgetState.MAX_WIDGET_ARTWORK_PX
                    )
            } else {
                null
            }
            com.example.widget.AuroraWidgetDispatcher.pushState(this@AuroraPlaybackService, state, artBmp)
        }
    }

    override fun onDestroy() {
        val app = application as AuroraApplication
        activeInstanceRef = null
        val disconnectedState = com.example.widget.AuroraWidgetDispatcher.getLastKnownState().copy(
            isPlaying = false,
            isSessionConnected = false
        )
        com.example.widget.AuroraWidgetDispatcher.pushState(this, disconnectedState, null)
        delayedStopJob?.cancel()
        periodicPersistJob?.cancel()
        periodicPersistJob = null
        exoPlayer?.let { player ->
            persistCurrentPlaybackAsync(app, player)
            playerListener?.let { player.removeListener(it) }
            playerListener = null
            player.release()
        }
        exoPlayer = null
        abandonAudioFocus()
        app.equalizerManager.release()
        mediaSession?.release()
        mediaSession = null
        cachedFallbackArtwork?.takeIf { !it.isRecycled }?.recycle()
        cachedFallbackArtwork = null
        cachedFallbackAccent = null
        serviceScope.cancel()
        super.onDestroy()
    }

    internal fun decodeSampledNotificationBitmap(
        data: ByteArray,
        targetPx: Int = 192,
        preferRgb565: Boolean = true
    ): Bitmap? {
        if (data.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (bounds.outWidth / (sampleSize * 2) >= targetPx &&
            bounds.outHeight / (sampleSize * 2) >= targetPx
        ) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = if (preferRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        }
        val decoded = runCatching {
            BitmapFactory.decodeByteArray(data, 0, data.size, decodeOpts)
        }.getOrNull() ?: return null

        val maxDim = maxOf(decoded.width, decoded.height)
        if (maxDim <= targetPx) return decoded

        val scale = targetPx.toFloat() / maxDim.toFloat()
        val scaledW = (decoded.width * scale).toInt().coerceAtLeast(1)
        val scaledH = (decoded.height * scale).toInt().coerceAtLeast(1)
        return runCatching {
            val scaled = Bitmap.createScaledBitmap(decoded, scaledW, scaledH, true)
            if (scaled !== decoded) decoded.recycle()
            scaled
        }.getOrElse { decoded }
    }
}
