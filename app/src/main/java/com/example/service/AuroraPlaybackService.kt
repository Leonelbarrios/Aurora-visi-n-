package com.example.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes as Media3AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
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
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.example.AuroraApplication
import com.example.MainActivity
import com.example.R
import com.example.domain.model.AuroraRepeatMode
import com.example.domain.model.GamingProfile
import com.example.domain.model.InterruptionPolicy
import com.example.gaming.AuroraEngineMode
import com.example.playback.StereoBalanceAudioProcessor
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
import kotlinx.coroutines.flow.map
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
    }

    private val stereoBalanceProcessor = StereoBalanceAudioProcessor()

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var exoPlayer: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private lateinit var audioManager: AudioManager
    private var focusRequest: AudioFocusRequest? = null

    private var interruptionPolicy: InterruptionPolicy = InterruptionPolicy.DUCK_VOLUME
    private var pausedByTransientFocusLoss: Boolean = false
    private var duckedVolume: Boolean = false
    private var userDesiredVolume: Float = 1f
    private var delayedStopJob: Job? = null
    private var latestFavoriteUris: Set<String> = emptySet()

    private val afChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        val player = exoPlayer ?: return@OnAudioFocusChangeListener
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                pausedByTransientFocusLoss = false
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
                when (interruptionPolicy) {
                    InterruptionPolicy.DUCK_VOLUME -> {
                        if (player.isPlaying) {
                            duckedVolume = true
                            player.volume = (userDesiredVolume * 0.22f).coerceIn(0.05f, 1f)
                        }
                    }
                    InterruptionPolicy.PAUSE_AND_RESUME -> {
                        if (player.isPlaying) {
                            pausedByTransientFocusLoss = true
                            player.pause()
                        }
                    }
                    InterruptionPolicy.PAUSE_MANUAL_RESUME -> {
                        pausedByTransientFocusLoss = false
                        if (player.isPlaying) {
                            player.pause()
                        }
                    }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (player.isPlaying) {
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
                if (pausedByTransientFocusLoss && interruptionPolicy == InterruptionPolicy.PAUSE_AND_RESUME) {
                    pausedByTransientFocusLoss = false
                    player.play()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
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
                    if (duckedVolume) {
                        duckedVolume = false
                        super.setVolume(userDesiredVolume)
                    }
                    super.play()
                }
            }

            override fun setPlayWhenReady(playWhenReady: Boolean) {
                if (playWhenReady) {
                    delayedStopJob?.cancel()
                    if (requestAudioFocus()) {
                        if (duckedVolume) {
                            duckedVolume = false
                            super.setVolume(userDesiredVolume)
                        }
                        super.setPlayWhenReady(true)
                    }
                } else {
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

        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (audioSessionId > 0) {
                    val eq = app.equalizerManager.state.value
                    app.equalizerManager.attachToAudioSession(audioSessionId, eq)
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                refreshNotificationActions(app)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                refreshNotificationActions(app)
                if (!isPlaying) {
                    val uri = player.currentMediaItem?.mediaId
                    val pos = player.currentPosition
                    serviceScope.launch(Dispatchers.IO) {
                        app.preferences.saveLastPlayback(uri, pos)
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                }
            }
        })

        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setNotificationId(NOTIFICATION_ID)
            .setChannelId(CHANNEL_ID)
            .setChannelName(R.string.notification_channel_name)
            .build().apply {
                setSmallIcon(R.drawable.ic_music_note)
            }
        setMediaNotificationProvider(notificationProvider)

        val sessionIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            sessionIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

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
                    val decoded = decodeSampledNotificationBitmap(data, targetPx = 192, preferRgb565 = isLowRam)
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
                        targetPx = 192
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
            userDesiredVolume = prefs.playerVolume
            stereoBalanceProcessor.setForcedBypass(isExtreme)
            stereoBalanceProcessor.setBalance(if (isExtreme) 0f else prefs.eqBalance)
            player.volume = userDesiredVolume
            player.skipSilenceEnabled = prefs.skipSilenceEnabled && !isExtreme
            player.setPlaybackSpeed(prefs.audioPlaybackSpeed)
            player.shuffleModeEnabled = prefs.shuffleEnabled
            player.repeatMode = when (prefs.repeatMode) {
                AuroraRepeatMode.OFF -> Player.REPEAT_MODE_OFF
                AuroraRepeatMode.ONE -> Player.REPEAT_MODE_ONE
                AuroraRepeatMode.ALL -> Player.REPEAT_MODE_ALL
            }
            if (player.audioSessionId > 0) {
                app.equalizerManager.attachToAudioSession(
                    player.audioSessionId,
                    app.equalizerManager.state.value.copy(
                        enabled = prefs.eqEnabled && !isExtreme,
                        activePresetId = prefs.eqPresetId,
                        bandLevelsMb = prefs.eqBandLevelsMb,
                        bassBoostStrength = prefs.eqBassStrength,
                        virtualizerStrength = prefs.eqVirtualizerStrength,
                        balance = prefs.eqBalance
                    )
                )
            }
            refreshNotificationActions(app)
        }

        // Keep notification action icons reactive to favorites & gaming mode changes
        serviceScope.launch {
            app.musicRepository.favoriteUris
                .collect { favs ->
                    latestFavoriteUris = favs
                    refreshNotificationActions(app)
                }
        }
        serviceScope.launch {
            app.gamingEngine.engineSpec
                .map { it.mode }
                .distinctUntilChanged()
                .collect { mode ->
                    val isExtreme = mode == AuroraEngineMode.GAMING_EXTREME
                    val snap = app.preferences.getSnapshot()
                    stereoBalanceProcessor.setForcedBypass(isExtreme)
                    if (isExtreme) {
                        stereoBalanceProcessor.setBalance(0f)
                        exoPlayer?.skipSilenceEnabled = false
                        app.artworkCache.clearAll()
                    } else {
                        stereoBalanceProcessor.setBalance(snap.eqBalance)
                        exoPlayer?.skipSilenceEnabled = snap.skipSilenceEnabled
                    }
                    refreshNotificationActions(app)
                }
        }
    }

    private fun buildCustomLayout(app: AuroraApplication): List<CommandButton> {
        val currentMediaId = exoPlayer?.currentMediaItem?.mediaId
        val isFav = currentMediaId != null && currentMediaId in latestFavoriteUris
        val isGamingExtreme = app.gamingEngine.engineSpec.value.mode == AuroraEngineMode.GAMING_EXTREME

        val favButton = CommandButton.Builder()
            .setSessionCommand(SessionCommand(CMD_TOGGLE_FAVORITE, Bundle.EMPTY))
            .setIconResId(if (isFav) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
            .setDisplayName(getString(if (isFav) R.string.notif_action_unfavorite else R.string.notif_action_favorite))
            .build()

        val gamingButton = CommandButton.Builder()
            .setSessionCommand(SessionCommand(CMD_TOGGLE_GAMING, Bundle.EMPTY))
            .setIconResId(R.drawable.ic_bolt)
            .setDisplayName(
                getString(if (isGamingExtreme) R.string.notif_action_gaming_off else R.string.notif_action_gaming_on)
            )
            .build()

        val stopButton = CommandButton.Builder()
            .setSessionCommand(SessionCommand(CMD_STOP_PLAYBACK, Bundle.EMPTY))
            .setIconResId(R.drawable.ic_close)
            .setDisplayName(getString(R.string.notif_action_stop))
            .build()

        return listOf(favButton, gamingButton, stopButton)
    }

    private fun refreshNotificationActions(app: AuroraApplication) {
        mediaSession?.setCustomLayout(buildCustomLayout(app))
    }

    private inner class AuroraSessionCallback : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(CMD_SET_INTERRUPTION_POLICY, Bundle.EMPTY))
                .add(SessionCommand(CMD_SET_BALANCE, Bundle.EMPTY))
                .add(SessionCommand(CMD_SET_SKIP_SILENCE, Bundle.EMPTY))
                .add(SessionCommand(CMD_TOGGLE_FAVORITE, Bundle.EMPTY))
                .add(SessionCommand(CMD_TOGGLE_GAMING, Bundle.EMPTY))
                .add(SessionCommand(CMD_STOP_PLAYBACK, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            val app = application as AuroraApplication
            when (customCommand.customAction) {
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
                    exoPlayer?.skipSilenceEnabled = enabled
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
                        val isExtreme = nextProfile == GamingProfile.EXTREME
                        stereoBalanceProcessor.setForcedBypass(isExtreme)
                        if (isExtreme) {
                            stereoBalanceProcessor.setBalance(0f)
                            app.equalizerManager.applyConfig(app.equalizerManager.state.value.copy(enabled = false))
                        } else {
                            val saved = app.preferences.getSnapshot()
                            stereoBalanceProcessor.setBalance(saved.eqBalance)
                            app.equalizerManager.applyConfig(
                                app.equalizerManager.state.value.copy(
                                    enabled = saved.eqEnabled,
                                    activePresetId = saved.eqPresetId,
                                    bandLevelsMb = saved.eqBandLevelsMb,
                                    bassBoostStrength = saved.eqBassStrength,
                                    virtualizerStrength = saved.eqVirtualizerStrength,
                                    balance = saved.eqBalance
                                )
                            )
                        }
                        refreshNotificationActions(app)
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                CMD_STOP_PLAYBACK -> {
                    delayedStopJob?.cancel()
                    exoPlayer?.let { player ->
                        val uri = player.currentMediaItem?.mediaId
                        val pos = player.currentPosition
                        serviceScope.launch(Dispatchers.IO) {
                            app.preferences.saveLastPlayback(uri, pos)
                        }
                        pausedByTransientFocusLoss = false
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
                    val item = MediaItem.Builder()
                        .setMediaId(uri)
                        .setUri(uri)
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
            audioManager.requestAudioFocus(req)
        } else {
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
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        val app = application as AuroraApplication
        exoPlayer?.let { player ->
            val uri = player.currentMediaItem?.mediaId
            val pos = player.currentPosition.coerceAtLeast(0L)
            if (uri != null) {
                kotlinx.coroutines.runBlocking(Dispatchers.IO) {
                    kotlinx.coroutines.withTimeoutOrNull(750L) {
                        app.preferences.saveLastPlayback(uri, pos)
                    }
                }
            }
            player.release()
        }
        exoPlayer = null
        abandonAudioFocus()
        app.equalizerManager.release()
        mediaSession?.release()
        mediaSession = null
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
