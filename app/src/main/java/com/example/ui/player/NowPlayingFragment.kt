package com.example.ui.player

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.SeekBar
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.core.FormatUtils
import com.example.databinding.FragmentNowPlayingBinding
import com.example.databinding.SheetNowPlayingAudioBinding
import com.example.domain.model.AuroraRepeatMode
import com.example.domain.model.NowPlayingArtworkStyle
import com.example.domain.model.PlaybackUiState
import com.example.domain.model.Track
import com.example.gaming.AuroraEngineMode
import com.example.performance.ArtworkCache
import com.example.presentation.MainViewModel
import com.example.ui.common.ArtworkBinder
import com.example.ui.common.AuroraArtworkPalette
import com.example.ui.common.AuroraDynamicPalette
import com.example.ui.common.AuroraHostNavigator
import com.example.ui.common.AuroraPersonalizationRuntime
import com.example.ui.common.AuroraThemeColors
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.GlassDialog
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

class NowPlayingFragment : Fragment() {

    private var _binding: FragmentNowPlayingBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()

    private var isSeeking = false
    private var showTotalDuration = false
    private var lastLoadedArtKey: String? = null
    private var lastAnimatedTrackUri: String? = null
    private var lastPlaybackMetaKey: String? = null
    private var lastNonZeroVolume: Float = 1f
    private var vinylSpinAnimator: ObjectAnimator? = null
    private var paletteTransitionAnimator: ValueAnimator? = null
    private var trackTransitionAnimator: ValueAnimator? = null
    private var artworkJob: Job? = null
    private var activeAudioSheet: BottomSheetDialog? = null

    private var activePalette: AuroraDynamicPalette? = null
    @ColorInt private var currentTopColor: Int = Color.TRANSPARENT
    @ColorInt private var currentAccentColor: Int = Color.TRANSPARENT
    @ColorInt private var currentControlColor: Int = Color.TRANSPARENT
    @ColorInt private var currentOnControlColor: Int = Color.TRANSPARENT

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentNowPlayingBinding.inflate(inflater, container, false)
        return binding.root
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val navigator = activity as? AuroraHostNavigator

        initBasePaletteColors()

        binding.btnNpClose.setOnClickListener { navigator?.navigateBack() }
        binding.btnNpControlCenter.setOnClickListener { navigator?.openControlCenter() }
        binding.btnNpEq.setOnClickListener { navigator?.openEqualizerScreen() }
        binding.npFormatBadge.setOnClickListener { navigator?.openEqualizerScreen() }
        binding.npSpeedBadge.setOnClickListener {
            val steps = listOf(0.85f, 1.0f, 1.25f, 1.5f)
            val current = viewModel.playbackState.value.playbackSpeed
            val idx = steps.indexOfFirst { abs(it - current) < 0.05f }
            val next = steps[(idx + 1) % steps.size]
            viewModel.setAudioPlaybackSpeed(next)
            Snackbar.make(binding.root, "Velocidad ${next}x", Snackbar.LENGTH_SHORT).show()
        }
        binding.btnNpTimer.setOnClickListener { showTimerDialog() }
        binding.btnNpAudio.setOnClickListener { showQuickAudioSheet(navigator) }
        binding.btnNpLyrics.setOnClickListener { navigator?.openLyricsScreen() }
        binding.npLyricsPreviewRow.setOnClickListener { navigator?.openLyricsScreen() }
        binding.btnNpQueue.setOnClickListener {
            QueueBottomSheetDialogFragment().show(childFragmentManager, "aurora_queue")
        }

        binding.btnNpPlayPause.setOnClickListener {
            viewModel.togglePlayPauseOrStart()
        }
        binding.btnNpNext.setOnClickListener { viewModel.nextTrack() }
        binding.btnNpPrev.setOnClickListener { viewModel.previousTrack() }
        binding.btnNpShuffle.setOnClickListener { viewModel.toggleShuffle() }
        binding.btnNpRepeat.setOnClickListener { viewModel.cycleRepeatMode() }

        binding.btnNpFavorite.setOnClickListener {
            val uri = viewModel.playbackState.value.currentTrack?.contentUri ?: return@setOnClickListener
            viewModel.toggleFavorite(uri)
        }
        binding.btnNpMore.setOnClickListener { anchor ->
            showNowPlayingMoreMenu(anchor, navigator)
        }
        binding.btnNpErrorRetry.setOnClickListener {
            val pb = viewModel.playbackState.value
            viewModel.clearPlaybackError()
            val queue = pb.queue
            if (queue.isNotEmpty() && pb.currentIndex in queue.indices) {
                viewModel.playTracks(queue, pb.currentIndex)
            } else {
                viewModel.togglePlayPauseOrStart()
            }
        }

        binding.npTimeRemaining.setOnClickListener {
            val pb = viewModel.playbackState.value
            if (pb.currentTrack != null && pb.durationMs <= 0L) return@setOnClickListener
            showTotalDuration = !showTotalDuration
            binding.npTimeRemaining.text = formatTimeEndLabel(
                positionMs = pb.positionMs,
                durationMs = pb.durationMs,
                hasTrack = pb.currentTrack != null
            )
        }

        // Prevent parent NestedScrollView from stealing horizontal scrubbing gestures on SeekBar
        binding.npSeekbar.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.parent?.requestDisallowInterceptTouchEvent(false)
            }
            false
        }

        binding.npSeekbar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = viewModel.playbackState.value.durationMs
                    if (dur <= 0L) return
                    val target = (dur * progress) / 1000L
                    binding.npTimeElapsed.text = FormatUtils.formatDuration(target)
                    binding.npTimeRemaining.text = formatTimeEndLabel(target, dur, hasTrack = true)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                if (viewModel.playbackState.value.durationMs > 0L) {
                    isSeeking = true
                }
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                if (!isSeeking) return
                isSeeking = false
                val dur = viewModel.playbackState.value.durationMs
                if (dur <= 0L) return
                val progress = seekBar?.progress ?: 0
                viewModel.seekTo((dur * progress) / 1000L)
            }
        })

        // Focused gesture zone on artwork (horizontal fling = next/prev, double tap = favorite, downward fling = minimize)
        val touchSlop = ViewConfiguration.get(requireContext()).scaledTouchSlop
        var artDownX = 0f
        var artDownY = 0f
        val artworkGestureDetector = GestureDetector(
            requireContext(),
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    val track = viewModel.playbackState.value.currentTrack ?: return false
                    val wasFav = track.contentUri in viewModel.favoriteUris.value
                    viewModel.toggleFavorite(track.contentUri)
                    Snackbar.make(
                        binding.root,
                        if (wasFav) "Quitado de favoritas" else "Agregado a favoritas",
                        Snackbar.LENGTH_SHORT
                    ).show()
                    return true
                }

                override fun onFling(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    velocityX: Float,
                    velocityY: Float
                ): Boolean {
                    val start = e1 ?: return false
                    val dx = e2.x - start.x
                    val dy = e2.y - start.y
                    return if (abs(dx) > abs(dy) && abs(dx) > 90f) {
                        if (dx < 0) viewModel.nextTrack() else viewModel.previousTrack()
                        true
                    } else if (dy > 130f && abs(dy) > abs(dx)) {
                        navigator?.navigateBack()
                        true
                    } else {
                        false
                    }
                }
            }
        )
        binding.npArtwork.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    artDownX = event.x
                    artDownY = event.y
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = abs(event.x - artDownX)
                    val dy = event.y - artDownY
                    if (dx > touchSlop || dy > touchSlop) {
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    } else if (dy < -touchSlop) {
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            artworkGestureDetector.onTouchEvent(event)
        }

        // Swipe down on drag handle to minimize without stealing child taps
        val headerMinimizeDetector = GestureDetector(
            requireContext(),
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true
                override fun onFling(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    velocityX: Float,
                    velocityY: Float
                ): Boolean {
                    val start = e1 ?: return false
                    val dx = e2.x - start.x
                    val dy = e2.y - start.y
                    if (dy > 90f && abs(dy) > abs(dx)) {
                        navigator?.navigateBack()
                        return true
                    }
                    return false
                }
            }
        )
        binding.npDragHandle.setOnTouchListener { _, event -> headerMinimizeDetector.onTouchEvent(event) }

        applyDefaultArtworkAura(currentAccentColor)
        observeState()
    }

    private fun initBasePaletteColors() {
        val ctx = requireContext()
        val canvas = AuroraThemeColors.resolve(ctx, R.attr.auroraColorCanvas, R.color.aurora_obsidian)
        val glowTop = AuroraThemeColors.resolve(ctx, R.attr.auroraColorCanvasGlowTop, R.color.aurora_dark_glow_top)
        val accent = AuroraThemeColors.resolve(ctx, R.attr.auroraColorAccent, R.color.aurora_electric_blue)
        val primary = AuroraThemeColors.resolve(ctx, androidx.appcompat.R.attr.colorPrimary, R.color.aurora_electric_blue)
        currentTopColor = glowTop.takeIf { it != Color.TRANSPARENT } ?: canvas
        currentAccentColor = accent
        currentControlColor = primary
        currentOnControlColor = androidx.core.content.ContextCompat.getColor(ctx, R.color.aurora_soft_white)
    }

    override fun onStop() {
        super.onStop()
        pauseOrCancelVisualMotion()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (hidden) {
            pauseOrCancelVisualMotion()
        } else if (_binding != null && isAdded) {
            val pb = viewModel.playbackState.value
            val spec = viewModel.engineSpec.value
            applyArtworkStyleAndSpin(
                style = viewModel.prefs.value.artworkStyle,
                isPlaying = pb.isPlaying,
                animationsEnabled = spec.animationsEnabled && !isHidden
            )
            updateArtworkAndAccent(pb.currentTrack?.contentUri, pb.currentTrack?.artworkUri)
        }
    }

    private fun pauseOrCancelVisualMotion() {
        vinylSpinAnimator?.let { anim ->
            if (anim.isStarted || anim.isRunning) anim.pause()
        }
        paletteTransitionAnimator?.cancel()
        paletteTransitionAnimator = null
        trackTransitionAnimator?.cancel()
        trackTransitionAnimator = null
    }

    private fun showQuickAudioSheet(navigator: AuroraHostNavigator?) {
        if (_binding == null || activeAudioSheet?.isShowing == true) return
        val sheetBinding = SheetNowPlayingAudioBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(requireContext()).apply {
            setContentView(sheetBinding.root)
            setOnDismissListener { activeAudioSheet = null }
        }
        dialog.window?.apply {
            setDimAmount(0.60f)
            findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { sheet ->
                sheet.setBackgroundResource(R.drawable.bg_glass_sheet)
                sheet.layoutParams?.width = ViewGroup.LayoutParams.MATCH_PARENT
            }
        }

        var updatingVolumeFromState = false
        fun bindFromCurrentState() {
            val pb = viewModel.playbackState.value
            val spec = viewModel.engineSpec.value
            val tier = AuroraGlassTier.fromEngineMode(spec.mode)
            val eqActive = viewModel.eqState.value.enabled && spec.mode != AuroraEngineMode.GAMING_EXTREME
            sheetBinding.npSheetAudioDsp.text = if (eqActive) "EQ ACTIVO" else "DSP DIRECTO"

            val volPct = (pb.volume * 100).toInt().coerceIn(0, 100)
            updatingVolumeFromState = true
            sheetBinding.npSheetVolumeSeekbar.progress = volPct
            sheetBinding.npSheetVolumeValue.text = getString(R.string.percent_value, volPct)
            sheetBinding.npSheetVolumeIcon.alpha = if (volPct == 0) 0.5f else 1f
            updatingVolumeFromState = false

            listOf(
                sheetBinding.npSheetSpeed085 to 0.85f,
                sheetBinding.npSheetSpeed100 to 1.0f,
                sheetBinding.npSheetSpeed125 to 1.25f,
                sheetBinding.npSheetSpeed150 to 1.5f
            ).forEach { (chip, speed) ->
                chip.glassTier = tier
                chip.isSelected = abs(pb.playbackSpeed - speed) < 0.05f
            }
            sheetBinding.npSheetVolumeIcon.glassTier = tier
            sheetBinding.npSheetOpenEq.glassTier = tier
            sheetBinding.npSheetOpenEq.visibility =
                if (spec.mode == AuroraEngineMode.GAMING_EXTREME) View.GONE else View.VISIBLE
        }

        bindFromCurrentState()

        sheetBinding.npSheetVolumeIcon.setOnClickListener {
            val currentVol = viewModel.playbackState.value.volume
            if (currentVol > 0.02f) {
                lastNonZeroVolume = currentVol
                viewModel.setVolume(0f)
            } else {
                viewModel.setVolume(lastNonZeroVolume.coerceIn(0.2f, 1f))
            }
            bindFromCurrentState()
        }

        sheetBinding.npSheetVolumeSeekbar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && !updatingVolumeFromState) {
                    sheetBinding.npSheetVolumeValue.text = getString(R.string.percent_value, progress)
                    sheetBinding.npSheetVolumeIcon.alpha = if (progress == 0) 0.5f else 1f
                    viewModel.setVolume(progress / 100f)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        sheetBinding.npSheetSpeed085.setOnClickListener { viewModel.setAudioPlaybackSpeed(0.85f); bindFromCurrentState() }
        sheetBinding.npSheetSpeed100.setOnClickListener { viewModel.setAudioPlaybackSpeed(1.0f); bindFromCurrentState() }
        sheetBinding.npSheetSpeed125.setOnClickListener { viewModel.setAudioPlaybackSpeed(1.25f); bindFromCurrentState() }
        sheetBinding.npSheetSpeed150.setOnClickListener { viewModel.setAudioPlaybackSpeed(1.5f); bindFromCurrentState() }
        sheetBinding.npSheetOpenEq.setOnClickListener {
            dialog.dismiss()
            navigator?.openEqualizerScreen()
        }

        activeAudioSheet = dialog
        dialog.show()
    }

    private fun showTimerDialog() {
        val labels = arrayOf(
            "Al terminar pista actual",
            "15 minutos",
            "30 minutos",
            "45 minutos",
            "60 minutos",
            "Desactivar"
        )
        val mins = intArrayOf(-1, 15, 30, 45, 60, 0)
        GlassDialog.builder(requireContext())
            .setTitle("Temporizador de apagado")
            .setItems(labels) { _, which ->
                when (val m = mins[which]) {
                    -1 -> viewModel.toggleSleepAfterCurrentTrack()
                    0 -> viewModel.cancelSleepTimer()
                    else -> viewModel.startSleepTimer(m)
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showNowPlayingMoreMenu(anchor: View, navigator: AuroraHostNavigator?) {
        val track = viewModel.playbackState.value.currentTrack
        PopupMenu(requireContext(), anchor).apply {
            if (track != null) {
                menu.add(0, 1, 0, "Agregar a playlist")
                menu.add(0, 2, 1, "Agregar a cola")
                menu.add(0, 9, 2, "Ver letra")
                menu.add(0, 10, 3, "Estadísticas de la pista")
                menu.add(0, 6, 4, "Ir al álbum")
                menu.add(0, 7, 5, "Ir al artista")
                menu.add(0, 3, 6, "Información")
            }
            menu.add(0, 8, 7, "Volumen y velocidad")
            menu.add(0, 4, 8, "Ir a Biblioteca")
            menu.add(0, 5, 9, "Centro de Control AURORA")
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> {
                        if (track != null) {
                            ArtworkBinder.showAddToPlaylistSheet(
                                context = requireContext(),
                                track = track,
                                playlists = viewModel.playlists.value,
                                onSelectPlaylist = { id -> viewModel.addTrackToPlaylist(id, track.contentUri) },
                                onCreateNewPlaylist = { name ->
                                    viewModel.createPlaylistAndAddTrack(name, track.contentUri)
                                }
                            )
                        }
                        true
                    }
                    2 -> {
                        if (track != null) viewModel.addToQueueEnd(track)
                        true
                    }
                    3 -> {
                        if (track != null) {
                            ArtworkBinder.showTrackInfoDialog(requireContext(), track) {
                                viewModel.evictTrackArtwork(track)
                                lastLoadedArtKey = null
                                updateArtworkAndAccent(track.contentUri, track.artworkUri)
                            }
                        }
                        true
                    }
                    4 -> {
                        navigator?.openLibraryScreen()
                        true
                    }
                    5 -> {
                        navigator?.openControlCenter()
                        true
                    }
                    6 -> {
                        val album = track?.album?.trim().orEmpty()
                        if (album.isNotEmpty()) navigator?.openLibraryAlbumGroup(album)
                        else navigator?.openLibraryAlbums()
                        true
                    }
                    7 -> {
                        val artist = track?.artist?.trim().orEmpty()
                        if (artist.isNotEmpty()) navigator?.openLibraryArtistGroup(artist)
                        else navigator?.openLibraryArtists()
                        true
                    }
                    8 -> {
                        showQuickAudioSheet(navigator)
                        true
                    }
                    9 -> {
                        navigator?.openLyricsScreen()
                        true
                    }
                    10 -> {
                        if (track != null) showTrackStatsDialog(track)
                        true
                    }
                    else -> false
                }
            }
            show()
        }
    }

    private fun showTrackStatsDialog(track: Track) {
        viewLifecycleOwner.lifecycleScope.launch {
            val stats = viewModel.getTrackStats(track.contentUri)
            if (!isAdded || _binding == null) return@launch
            val message = if (stats == null) {
                "${track.title}\n\nAún no hay reproducciones registradas para esta pista en este dispositivo."
            } else {
                val timeStr = com.example.ui.stats.MusicStatsFragment.formatListeningDuration(stats.totalListeningMs)
                val favStr = if (stats.isFavorite) "Sí" else "No"
                buildString {
                    appendLine(track.title)
                    appendLine()
                    appendLine("Reproducciones iniciadas: ${stats.playCount}")
                    appendLine("Completas (≥80%): ${stats.completedCount}")
                    appendLine("Parciales (≥5 s): ${stats.partialCount}")
                    appendLine("Tiempo real escuchado: $timeStr")
                    append("Favorita: $favStr")
                }
            }
            GlassDialog.builder(requireContext())
                .setTitle(getString(R.string.stats_track_dialog_title))
                .setMessage(message)
                .setPositiveButton(getString(R.string.action_close), null)
                .show()
        }
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.engineSpec.collect { spec ->
                        val tier = AuroraGlassTier.fromEngineMode(spec.mode)
                        binding.btnNpClose.glassTier = tier
                        binding.btnNpMore.glassTier = tier
                        binding.btnNpControlCenter.glassTier = tier
                        binding.btnNpEq.glassTier = tier
                        binding.btnNpTimer.glassTier = tier
                        binding.btnNpAudio.glassTier = tier
                        binding.btnNpLyrics.glassTier = tier
                        binding.btnNpQueue.glassTier = tier
                        binding.btnNpFavorite.glassTier = tier
                        binding.btnNpPrev.glassTier = tier
                        binding.btnNpNext.glassTier = tier

                        val secondaryVis = if (spec.fullControlsVisible) View.VISIBLE else View.GONE
                        binding.btnNpShuffle.visibility = secondaryVis
                        binding.btnNpRepeat.visibility = secondaryVis
                        binding.btnNpEq.visibility = secondaryVis
                        binding.btnNpTimer.visibility = secondaryVis
                        binding.btnNpAudio.visibility = secondaryVis
                        binding.npArtworkFrame.visibility =
                            if (spec.artworkAllowed) View.VISIBLE else View.GONE
                        binding.npArtworkAura.visibility =
                            if (spec.mode == AuroraEngineMode.GAMING_EXTREME) View.GONE else View.VISIBLE
                        updateLyricsPreview(viewModel.playbackState.value.positionMs)

                        applyArtworkStyleAndSpin(
                            style = viewModel.prefs.value.artworkStyle,
                            isPlaying = viewModel.playbackState.value.isPlaying,
                            animationsEnabled = spec.animationsEnabled && !isHidden
                        )

                        if (!spec.dynamicArtworkColors || !spec.artworkAllowed) {
                            resetDynamicThemeChrome(animate = spec.animationsEnabled)
                        } else {
                            val current = viewModel.playbackState.value.currentTrack
                            lastLoadedArtKey = null
                            updateArtworkAndAccent(current?.contentUri, current?.artworkUri)
                        }
                    }
                }

                launch {
                    viewModel.prefs.collect { prefs ->
                        val spec = viewModel.engineSpec.value
                        applyPlayerCustomizationPrefs(prefs, spec)
                        applyArtworkStyleAndSpin(
                            style = prefs.artworkStyle,
                            isPlaying = viewModel.playbackState.value.isPlaying,
                            animationsEnabled = AuroraPersonalizationRuntime.effectiveAnimationsEnabled(
                                requireContext(),
                                spec.animationsEnabled
                            ) && !isHidden
                        )
                        binding.btnNpClose.refreshPersonalization()
                        binding.btnNpMore.refreshPersonalization()
                        binding.btnNpControlCenter.refreshPersonalization()
                        binding.btnNpEq.refreshPersonalization()
                        binding.btnNpFavorite.refreshPersonalization()
                        binding.btnNpPrev.refreshPersonalization()
                        binding.btnNpNext.refreshPersonalization()
                        binding.btnNpTimer.refreshPersonalization()
                        binding.btnNpAudio.refreshPersonalization()
                        binding.btnNpLyrics.refreshPersonalization()
                        binding.btnNpQueue.refreshPersonalization()
                        updateLyricsPreview(viewModel.playbackState.value.positionMs)
                        val allowDynamicNow = spec.dynamicArtworkColors &&
                            spec.artworkAllowed &&
                            prefs.dynamicColorMode != com.example.domain.model.DynamicColorMode.DISABLED &&
                            prefs.dynamicColorMode != com.example.domain.model.DynamicColorMode.THEME_ACCENT
                        if (!allowDynamicNow || lastLoadedArtKey == null) {
                            AuroraPersonalizationRuntime.applyBackdrop(
                                binding.nowPlayingRoot,
                                spec.mode,
                                prefs.backdropStyle
                            )
                        }
                        val current = viewModel.playbackState.value.currentTrack
                        if (prefs.dynamicColorMode == com.example.domain.model.DynamicColorMode.MANUAL_ACCENT &&
                            spec.mode != AuroraEngineMode.GAMING_EXTREME
                        ) {
                            val manual = prefs.manualAccentArgb
                            if (manual != null) {
                                val ctx = requireContext()
                                val canvas = AuroraThemeColors.resolve(ctx, R.attr.auroraColorCanvas, R.color.aurora_obsidian)
                                val textPrimary = AuroraThemeColors.resolve(ctx, R.attr.auroraColorTextPrimary, R.color.aurora_soft_white)
                                val textSecondary = AuroraThemeColors.resolve(ctx, R.attr.auroraColorTextSecondary, R.color.aurora_muted_silver)
                                val pal = AuroraArtworkPalette.buildManualAccentPalette(
                                    manualAccent = manual,
                                    isLightTheme = ColorUtils.calculateLuminance(canvas) > 0.5,
                                    canvasColor = canvas,
                                    textPrimaryColor = textPrimary,
                                    textSecondaryColor = textSecondary
                                )
                                applyDynamicPaletteChrome(pal, animate = false)
                            }
                        } else if (current != null && spec.dynamicArtworkColors &&
                            prefs.dynamicColorMode == com.example.domain.model.DynamicColorMode.ARTWORK_DYNAMIC
                        ) {
                            updateArtworkAndAccent(current.contentUri, current.artworkUri)
                        }
                    }
                }

                launch {
                    viewModel.playbackState.collect { pb ->
                        val track = pb.currentTrack
                        val spec = viewModel.engineSpec.value
                        val eqActive = viewModel.eqState.value.enabled &&
                            spec.mode != AuroraEngineMode.GAMING_EXTREME
                        val isFav = track != null && track.contentUri in viewModel.favoriteUris.value
                        val volPct = (pb.volume * 100).toInt().coerceIn(0, 100)
                        val metaKey = "${track?.contentUri}|${track?.artworkUri}|${track?.title}|${track?.artist}|${track?.album}|" +
                            "${pb.isPlaying}|${pb.isBuffering}|${pb.isEnded}|${pb.isServiceConnected}|${pb.errorMessage}|" +
                            "${pb.shuffleEnabled}|${pb.repeatMode}|${pb.playbackSpeed}|${pb.queue.size}|" +
                            "${pb.currentIndex}|${pb.durationMs}|$eqActive|$isFav|$volPct|${spec.mode}|${viewModel.prefs.value.artworkStyle}"

                        if (lastPlaybackMetaKey != metaKey) {
                            lastPlaybackMetaKey = metaKey
                            val trackChanged = lastAnimatedTrackUri != null &&
                                track?.contentUri != null &&
                                lastAnimatedTrackUri != track.contentUri
                            if (trackChanged && spec.animationsEnabled && !isHidden) {
                                animateMetadataSwap()
                            }
                            lastAnimatedTrackUri = track?.contentUri

                            bindMetadataAndStatus(pb, track, isFav, eqActive, volPct, spec.artworkAllowed, spec.animationsEnabled)
                            updateArtworkAndAccent(track?.contentUri, track?.artworkUri)
                            if (spec.mode != AuroraEngineMode.GAMING_EXTREME) {
                                viewModel.ensureLyricsLoaded(track)
                            }
                        }
                        updateLyricsPreview(pb.positionMs)

                        if (!isSeeking) {
                            val hasValidDuration = pb.durationMs > 0L
                            binding.npSeekbar.isEnabled = track != null && hasValidDuration
                            if (hasValidDuration) {
                                val pos = pb.positionMs.coerceIn(0L, pb.durationMs)
                                binding.npSeekbar.progress = ((pos * 1000L) / pb.durationMs).toInt().coerceIn(0, 1000)
                                binding.npTimeElapsed.text = FormatUtils.formatDuration(pos)
                                binding.npTimeRemaining.text = formatTimeEndLabel(pos, pb.durationMs, hasTrack = true)
                            } else {
                                binding.npSeekbar.progress = 0
                                binding.npTimeElapsed.text = FormatUtils.formatDuration(pb.positionMs.coerceAtLeast(0L))
                                binding.npTimeRemaining.text = formatTimeEndLabel(
                                    positionMs = pb.positionMs.coerceAtLeast(0L),
                                    durationMs = 0L,
                                    hasTrack = track != null
                                )
                            }
                        }

                        when {
                            pb.sleepAfterCurrentTrack -> {
                                binding.npSleepBadge.visibility = View.VISIBLE
                                binding.npSleepBadge.text = getString(R.string.np_sleep_end_of_track)
                                binding.btnNpTimer.setText("Fin pista")
                            }
                            pb.sleepTimerRemainingMs > 0L -> {
                                binding.npSleepBadge.visibility = View.VISIBLE
                                binding.npSleepBadge.text = getString(
                                    R.string.np_sleep_badge_format,
                                    FormatUtils.formatDuration(pb.sleepTimerRemainingMs)
                                )
                                binding.btnNpTimer.setText(FormatUtils.formatDuration(pb.sleepTimerRemainingMs))
                            }
                            else -> {
                                binding.npSleepBadge.visibility = View.GONE
                                binding.btnNpTimer.setText("Apagado")
                            }
                        }
                    }
                }

                launch {
                    viewModel.favoriteUris.collect { favs ->
                        val uri = viewModel.playbackState.value.currentTrack?.contentUri
                        val isFav = uri != null && uri in favs
                        binding.btnNpFavorite.isSelected = isFav
                        binding.btnNpFavorite.setImageResource(
                            if (isFav) R.drawable.ic_favorite else R.drawable.ic_favorite_border
                        )
                        binding.btnNpFavorite.contentDescription = getString(
                            if (isFav) R.string.np_cd_favorite_remove else R.string.np_cd_favorite_add
                        )
                    }
                }

                launch {
                    viewModel.eqState.collect { eq ->
                        val pb = viewModel.playbackState.value
                        val eqActive = eq.enabled && viewModel.engineSpec.value.mode != AuroraEngineMode.GAMING_EXTREME
                        updateFormatBadge(
                            track = pb.currentTrack,
                            isBuffering = pb.isBuffering,
                            queueSize = pb.queue.size,
                            currentIndex = pb.currentIndex,
                            eqActive = eqActive
                        )
                    }
                }

                launch {
                    viewModel.currentLyrics.collect {
                        updateLyricsPreview(viewModel.playbackState.value.positionMs)
                    }
                }
            }
        }
    }

    private fun applyPlayerCustomizationPrefs(
        prefs: com.example.preferences.AuroraPrefsSnapshot,
        spec: com.example.gaming.GamingEngineSpec
    ) {
        if (_binding == null) return
        val isExtreme = spec.mode == AuroraEngineMode.GAMING_EXTREME

        // Secondary info visibility (album / format / speed / status chips)
        val showSecondary = prefs.npShowSecondaryInfo && !isExtreme
        binding.npHeaderPills.visibility = if (showSecondary) View.VISIBLE else View.GONE
        binding.npPlaybackStatus.visibility = if (showSecondary) View.VISIBLE else View.GONE

        // Compact vs expanded Now Playing hero dimensions
        val frameDp = if (prefs.npCompactLayout) 208 else 264
        val artDp = if (prefs.npCompactLayout) 188 else 240
        val density = resources.displayMetrics.density
        val frameLp = binding.npArtworkFrame.layoutParams
        val targetFramePx = (frameDp * density).toInt()
        if (frameLp != null && (frameLp.width != targetFramePx || frameLp.height != targetFramePx)) {
            frameLp.width = targetFramePx
            frameLp.height = targetFramePx
            binding.npArtworkFrame.layoutParams = frameLp
        }
        val artLp = binding.npArtwork.layoutParams
        val targetArtPx = (artDp * density).toInt()
        if (artLp != null && (artLp.width != targetArtPx || artLp.height != targetArtPx)) {
            artLp.width = targetArtPx
            artLp.height = targetArtPx
            binding.npArtwork.layoutParams = artLp
        }

        // Decorative aura intensity
        binding.npArtworkAura.alpha = if (isExtreme) 0f else prefs.decorativeIntensity.coerceIn(0f, 1f)

        // Progress indicator style
        binding.npSeekbar.scaleY = when (prefs.npProgressStyle) {
            com.example.domain.model.AuroraProgressStyle.THIN -> 0.72f
            com.example.domain.model.AuroraProgressStyle.STANDARD -> 1.0f
            com.example.domain.model.AuroraProgressStyle.CAPSULE -> 1.55f
        }

        // Play/Pause control style
        val ctx = requireContext()
        val accent = activePalette?.accentColor ?: AuroraThemeColors.resolve(
            ctx, R.attr.auroraColorAccent, R.color.aurora_ice_cyan
        )
        val surface = activePalette?.controlSurfaceColor ?: AuroraThemeColors.resolve(
            ctx, androidx.appcompat.R.attr.colorPrimary, R.color.aurora_electric_blue
        )
        val onSurface = activePalette?.onControlColor ?: androidx.core.content.ContextCompat.getColor(
            ctx, R.color.aurora_soft_white
        )
        val (bg, tint) = com.example.ui.common.AuroraThemeResolver.buildControlDrawable(
            context = ctx,
            controlStyle = prefs.npControlStyle,
            surfaceColor = surface,
            accentColor = accent,
            onSurfaceColor = onSurface
        )
        binding.btnNpPlayPause.background = bg
        binding.btnNpPlayPause.imageTintList = ColorStateList.valueOf(tint)
    }

    private fun updateLyricsPreview(positionMs: Long) {
        if (_binding == null) return
        val doc = viewModel.currentLyrics.value
        val spec = viewModel.engineSpec.value
        val showPref = viewModel.prefs.value.npShowLyricsPreview
        if (isHidden || !showPref || doc.isEmpty || spec.mode == AuroraEngineMode.GAMING_EXTREME) {
            binding.npLyricsPreviewRow.visibility = View.GONE
            return
        }
        val lineText = if (doc.isSynced) {
            val idx = com.example.lyrics.LrcParser.findActiveLineIndex(
                doc.lines,
                positionMs,
                doc.metadata.offsetMs
            )
            doc.lines.getOrNull(idx)?.text
                ?: doc.lines.firstOrNull { it.text.isNotBlank() }?.text
        } else {
            doc.lines.firstOrNull { it.text.isNotBlank() }?.text
        }.orEmpty()
        if (lineText.isBlank()) {
            binding.npLyricsPreviewRow.visibility = View.GONE
        } else {
            binding.npLyricsPreviewRow.visibility = View.VISIBLE
            binding.npLyricsPreviewText.text = lineText
        }
    }

    private fun bindMetadataAndStatus(
        pb: PlaybackUiState,
        track: Track?,
        isFav: Boolean,
        eqActive: Boolean,
        volPct: Int,
        artworkAllowed: Boolean,
        animationsEnabled: Boolean
    ) {
        if (track == null) {
            binding.npTitle.text = getString(R.string.np_title_empty)
            binding.npArtistAlbum.text = getString(R.string.np_artist_empty)
        } else {
            val cleanTitle = sanitizeLabel(track.title)
            val cleanArtist = sanitizeLabel(track.artist)
            val cleanAlbum = sanitizeLabel(track.album)
            binding.npTitle.text = cleanTitle.ifEmpty { getString(R.string.np_unknown_title) }
            val displayArtist = cleanArtist.ifEmpty { getString(R.string.np_unknown_artist) }
            binding.npArtistAlbum.text = when {
                cleanAlbum.isNotEmpty() && !cleanAlbum.equals(cleanArtist, ignoreCase = true) ->
                    "$displayArtist · $cleanAlbum"
                else -> displayArtist
            }
        }

        // Honest playback / connection / error state presentation
        if (!pb.errorMessage.isNullOrBlank()) {
            binding.npErrorBanner.visibility = View.VISIBLE
            binding.npErrorText.text = sanitizeLabel(pb.errorMessage)
        } else {
            binding.npErrorBanner.visibility = View.GONE
        }

        val statusText: String? = when {
            track == null -> null
            !pb.errorMessage.isNullOrBlank() -> null
            !pb.isServiceConnected -> getString(R.string.np_status_disconnected)
            pb.isBuffering -> getString(R.string.np_status_buffering)
            pb.isEnded -> getString(R.string.np_status_ended)
            pb.durationMs <= 0L -> getString(R.string.np_status_unknown_duration)
            !pb.isPlaying -> getString(R.string.np_status_paused)
            else -> null
        }
        if (statusText != null) {
            binding.npPlaybackStatus.visibility = View.VISIBLE
            binding.npPlaybackStatus.text = statusText
        } else {
            binding.npPlaybackStatus.visibility = View.GONE
        }

        updateFormatBadge(
            track = track,
            isBuffering = pb.isBuffering,
            queueSize = pb.queue.size,
            currentIndex = pb.currentIndex,
            eqActive = eqActive
        )
        binding.npSpeedBadge.text = getString(
            R.string.playback_speed_badge,
            pb.playbackSpeed.toString()
        )

        binding.btnNpPlayPause.setImageResource(
            if (pb.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        )
        binding.btnNpPlayPause.contentDescription = getString(
            if (pb.isPlaying) R.string.np_cd_pause else R.string.np_cd_play
        )

        val shuffleColor = if (pb.shuffleEnabled) {
            activePalette?.accentColor ?: currentAccentColor
        } else {
            AuroraThemeColors.resolve(requireContext(), R.attr.auroraColorTextSecondary, R.color.aurora_muted_silver)
        }
        binding.btnNpShuffle.setColorFilter(shuffleColor)

        val repeatIcon = if (pb.repeatMode == AuroraRepeatMode.ONE) {
            R.drawable.ic_repeat_one
        } else {
            R.drawable.ic_repeat
        }
        binding.btnNpRepeat.setImageResource(repeatIcon)
        val repeatColor = if (pb.repeatMode == AuroraRepeatMode.OFF) {
            AuroraThemeColors.resolve(requireContext(), R.attr.auroraColorTextSecondary, R.color.aurora_muted_silver)
        } else {
            activePalette?.accentColor ?: currentAccentColor
        }
        binding.btnNpRepeat.setColorFilter(repeatColor)

        if (pb.volume > 0.02f) {
            lastNonZeroVolume = pb.volume
        }
        binding.btnNpAudio.alpha = if (volPct == 0) 0.55f else 1f
        binding.btnNpAudio.contentDescription = "Volumen y velocidad ($volPct%)"

        binding.btnNpFavorite.isSelected = isFav
        binding.btnNpFavorite.setImageResource(
            if (isFav) R.drawable.ic_favorite else R.drawable.ic_favorite_border
        )
        binding.btnNpFavorite.contentDescription = getString(
            if (isFav) R.string.np_cd_favorite_remove else R.string.np_cd_favorite_add
        )

        binding.npArtworkFrame.visibility = if (artworkAllowed) View.VISIBLE else View.GONE
        applyArtworkStyleAndSpin(
            style = viewModel.prefs.value.artworkStyle,
            isPlaying = pb.isPlaying,
            animationsEnabled = animationsEnabled && !isHidden
        )
    }

    private fun sanitizeLabel(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.replace(Regex("[\\p{Cntrl}&&[^\n\t]]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun animateMetadataSwap() {
        if (_binding == null || !AuroraPersonalizationRuntime.areSystemAnimatorsEnabled(requireContext())) return
        trackTransitionAnimator?.cancel()
        val shiftPx = 8f * resources.displayMetrics.density
        binding.npMetaBlock.alpha = 0.72f
        binding.npMetaBlock.translationY = shiftPx
        trackTransitionAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 180L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val b = _binding ?: return@addUpdateListener
                val t = anim.animatedValue as Float
                b.npMetaBlock.alpha = 0.72f + (0.28f * t)
                b.npMetaBlock.translationY = shiftPx * (1f - t)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    _binding?.npMetaBlock?.apply {
                        alpha = 1f
                        translationY = 0f
                    }
                }
            })
            start()
        }
    }

    private fun formatTimeEndLabel(
        positionMs: Long,
        durationMs: Long,
        hasTrack: Boolean = true
    ): String {
        if (hasTrack && durationMs <= 0L) return getString(R.string.np_unknown_duration)
        return if (showTotalDuration) {
            FormatUtils.formatDuration(durationMs.coerceAtLeast(0L))
        } else {
            val rem = (durationMs - positionMs).coerceAtLeast(0L)
            "-${FormatUtils.formatDuration(rem)}"
        }
    }

    private fun updateFormatBadge(
        track: Track?,
        isBuffering: Boolean,
        queueSize: Int,
        currentIndex: Int,
        eqActive: Boolean
    ) {
        binding.npFormatBadge.text = if (track != null) {
            val mimeShort = track.mimeType.substringAfter("/", "AUDIO")
                .ifBlank { "AUDIO" }
                .uppercase()
            val origin = if (track.isSafSource) "SAF" else "LOCAL"
            val dspTag = if (eqActive) "EQ ON" else "DSP DIRECTO"
            val queueSuffix = if (queueSize > 1 && currentIndex >= 0) " · ${currentIndex + 1}/$queueSize" else ""
            if (isBuffering) {
                "$mimeShort · CARGANDO…$queueSuffix"
            } else {
                "$mimeShort · $origin · $dspTag$queueSuffix"
            }
        } else {
            if (eqActive) "OFFLINE · EQ ON" else "OFFLINE · DSP DIRECTO"
        }
    }

    private fun applyDefaultArtworkAura(@ColorInt accentColor: Int) {
        if (_binding == null) return
        val auraDensity = resources.displayMetrics.density
        val glowCore = ColorUtils.setAlphaComponent(accentColor, 0x4A)
        val glowMid = ColorUtils.setAlphaComponent(accentColor, 0x16)
        binding.npArtworkAura.background = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = 132f * auraDensity
            colors = intArrayOf(glowCore, glowMid, Color.TRANSPARENT)
        }
    }

    private fun updateArtworkAndAccent(trackUri: String?, artworkUri: String?) {
        if (_binding == null) return
        val spec = viewModel.engineSpec.value

        if (!spec.artworkAllowed || trackUri.isNullOrBlank()) {
            artworkJob?.cancel()
            artworkJob = null
            lastLoadedArtKey = null
            binding.npArtworkPlaceholder.visibility = View.GONE
            binding.npArtwork.background = null
            binding.npArtwork.scaleType = ImageView.ScaleType.CENTER_CROP
            binding.npArtwork.setImageResource(R.drawable.img_aurora_cover)
            resetDynamicThemeChrome(animate = spec.animationsEnabled && !isHidden)
            return
        }

        val targetPx = if (spec.mode == AuroraEngineMode.GAMING_BALANCED) {
            BALANCED_ARTWORK_PX
        } else {
            ArtworkCache.MAX_ARTWORK_PX
        }
        val key = "$trackUri|$artworkUri|${spec.mode}|${spec.dynamicArtworkColors}"
        if (lastLoadedArtKey == key) return
        lastLoadedArtKey = key

        // Fast synchronous RAM preview across sizes if already decoded
        val peeked = viewModel.artworkCache.peekCachedBitmap(trackUri, artworkUri)
        if (peeked != null && !peeked.isRecycled) {
            binding.npArtworkPlaceholder.visibility = View.GONE
            binding.npArtwork.background = null
            binding.npArtwork.scaleType = ImageView.ScaleType.CENTER_CROP
            binding.npArtwork.setImageBitmap(peeked)
        } else {
            binding.npArtwork.setImageDrawable(null)
            binding.npArtwork.setBackgroundResource(R.drawable.bg_artwork_frame)
            binding.npArtworkPlaceholder.visibility = View.VISIBLE
        }

        artworkJob?.cancel()
        artworkJob = viewLifecycleOwner.lifecycleScope.launch {
            val bitmap = viewModel.artworkCache.loadThumbnail(trackUri, artworkUri, targetPx)
            if (_binding == null || lastLoadedArtKey != key) return@launch

            if (bitmap != null && !bitmap.isRecycled) {
                binding.npArtworkPlaceholder.visibility = View.GONE
                binding.npArtwork.background = null
                binding.npArtwork.scaleType = ImageView.ScaleType.CENTER_CROP
                binding.npArtwork.setImageBitmap(bitmap)

                val colorMode = viewModel.prefs.value.dynamicColorMode
                if (spec.dynamicArtworkColors &&
                    colorMode == com.example.domain.model.DynamicColorMode.ARTWORK_DYNAMIC
                ) {
                    val palette = computeDynamicPalette(
                        bitmap = bitmap,
                        paletteKey = artworkUri ?: trackUri
                    )
                    if (_binding != null && lastLoadedArtKey == key) {
                        applyDynamicPaletteChrome(
                            palette = palette,
                            animate = AuroraPersonalizationRuntime.effectiveAnimationsEnabled(
                                requireContext(),
                                spec.animationsEnabled
                            ) && !isHidden
                        )
                    }
                } else if (colorMode == com.example.domain.model.DynamicColorMode.MANUAL_ACCENT &&
                    spec.mode != AuroraEngineMode.GAMING_EXTREME
                ) {
                    val manual = viewModel.prefs.value.manualAccentArgb
                    if (manual != null) {
                        val ctx = requireContext()
                        val canvas = AuroraThemeColors.resolve(ctx, R.attr.auroraColorCanvas, R.color.aurora_obsidian)
                        val textPrimary = AuroraThemeColors.resolve(ctx, R.attr.auroraColorTextPrimary, R.color.aurora_soft_white)
                        val textSecondary = AuroraThemeColors.resolve(ctx, R.attr.auroraColorTextSecondary, R.color.aurora_muted_silver)
                        val palette = AuroraArtworkPalette.buildManualAccentPalette(
                            manualAccent = manual,
                            isLightTheme = ColorUtils.calculateLuminance(canvas) > 0.5,
                            canvasColor = canvas,
                            textPrimaryColor = textPrimary,
                            textSecondaryColor = textSecondary
                        )
                        applyDynamicPaletteChrome(palette = palette, animate = false)
                    } else {
                        resetDynamicThemeChrome(animate = false)
                    }
                } else {
                    resetDynamicThemeChrome(animate = false)
                }
            } else {
                // Clean, coherent missing/corrupt art fallback without broken UI
                binding.npArtwork.setImageDrawable(null)
                binding.npArtwork.setBackgroundResource(R.drawable.bg_artwork_frame)
                binding.npArtworkPlaceholder.visibility = View.VISIBLE
                resetDynamicThemeChrome(animate = spec.animationsEnabled && !isHidden)
            }
        }
    }

    private suspend fun computeDynamicPalette(
        bitmap: android.graphics.Bitmap,
        paletteKey: String
    ): AuroraDynamicPalette {
        val ctx = requireContext()
        val canvas = AuroraThemeColors.resolve(ctx, R.attr.auroraColorCanvas, R.color.aurora_obsidian)
        val textPrimary = AuroraThemeColors.resolve(ctx, R.attr.auroraColorTextPrimary, R.color.aurora_soft_white)
        val textSecondary = AuroraThemeColors.resolve(ctx, R.attr.auroraColorTextSecondary, R.color.aurora_muted_silver)
        val fallbackAccent = AuroraThemeColors.resolve(ctx, R.attr.auroraColorAccent, R.color.aurora_electric_blue)
        val isLight = ColorUtils.calculateLuminance(canvas) > 0.5
        return viewModel.artworkCache.extractDynamicPalette(
            bitmap = bitmap,
            paletteKey = paletteKey,
            isLightTheme = isLight,
            canvasColor = canvas,
            textPrimaryColor = textPrimary,
            textSecondaryColor = textSecondary,
            fallbackAccent = fallbackAccent
        )
    }

    private fun resetDynamicThemeChrome(animate: Boolean) {
        if (_binding == null) return
        val ctx = requireContext()
        val canvas = AuroraThemeColors.resolve(ctx, R.attr.auroraColorCanvas, R.color.aurora_obsidian)
        val textPrimary = AuroraThemeColors.resolve(ctx, R.attr.auroraColorTextPrimary, R.color.aurora_soft_white)
        val textSecondary = AuroraThemeColors.resolve(ctx, R.attr.auroraColorTextSecondary, R.color.aurora_muted_silver)
        val accent = AuroraThemeColors.resolve(ctx, R.attr.auroraColorAccent, R.color.aurora_electric_blue)
        val isLight = ColorUtils.calculateLuminance(canvas) > 0.5
        val fallback = AuroraArtworkPalette.buildFallbackPalette(
            isLightTheme = isLight,
            canvasColor = canvas,
            textPrimaryColor = textPrimary,
            textSecondaryColor = textSecondary,
            fallbackAccent = accent
        )
        activePalette = null
        val mode = viewModel.engineSpec.value.mode
        val backdropStyle = viewModel.prefs.value.backdropStyle
        if (animate && AuroraPersonalizationRuntime.areSystemAnimatorsEnabled(ctx)) {
            applyDynamicPaletteChrome(fallback, animate = true) {
                if (_binding != null && activePalette == null) {
                    AuroraPersonalizationRuntime.applyBackdrop(binding.nowPlayingRoot, mode, backdropStyle)
                }
            }
        } else {
            paletteTransitionAnimator?.cancel()
            paletteTransitionAnimator = null
            currentTopColor = fallback.backdropTopColor
            currentAccentColor = fallback.accentColor
            currentControlColor = fallback.controlSurfaceColor
            currentOnControlColor = fallback.onControlColor
            applyDefaultArtworkAura(fallback.accentColor)
            binding.npSeekbar.resetThemeTint()
            binding.btnNpPlayPause.setBackgroundResource(R.drawable.bg_circle_primary)
            binding.btnNpPlayPause.imageTintList = ColorStateList.valueOf(
                androidx.core.content.ContextCompat.getColor(ctx, R.color.aurora_soft_white)
            )
            AuroraPersonalizationRuntime.applyBackdrop(binding.nowPlayingRoot, mode, backdropStyle)
        }
    }

    private fun applyDynamicPaletteChrome(
        palette: AuroraDynamicPalette,
        animate: Boolean,
        onComplete: (() -> Unit)? = null
    ) {
        if (_binding == null) return
        activePalette = if (palette.usedFallback) null else palette
        val ctx = requireContext()
        val canvasBase = palette.backdropBottomColor
        val fromTop = currentTopColor
        val fromAccent = currentAccentColor
        val fromControl = currentControlColor
        val fromOnControl = currentOnControlColor
        val specStroke = AuroraThemeColors.resolve(ctx, R.attr.auroraColorBorderSpecular, R.color.aurora_glass_border)

        fun renderStep(
            @ColorInt topCol: Int,
            @ColorInt accentCol: Int,
            @ColorInt controlCol: Int,
            @ColorInt onControlCol: Int
        ) {
            val b = _binding ?: return
            currentTopColor = topCol
            currentAccentColor = accentCol
            currentControlColor = controlCol
            currentOnControlColor = onControlCol

            b.nowPlayingRoot.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(topCol, canvasBase)
            )
            applyDefaultArtworkAura(accentCol)
            b.npSeekbar.applyDynamicTint(accentColor = accentCol)

            val (controlBg, controlTint) = com.example.ui.common.AuroraThemeResolver.buildControlDrawable(
                context = ctx,
                controlStyle = viewModel.prefs.value.npControlStyle,
                surfaceColor = controlCol,
                accentColor = accentCol,
                onSurfaceColor = onControlCol
            )
            b.btnNpPlayPause.background = controlBg
            b.btnNpPlayPause.imageTintList = ColorStateList.valueOf(controlTint)
            b.npArtworkAura.alpha = if (viewModel.engineSpec.value.mode == AuroraEngineMode.GAMING_EXTREME) {
                0f
            } else {
                viewModel.prefs.value.decorativeIntensity.coerceIn(0f, 1f)
            }

            val pb = viewModel.playbackState.value
            if (pb.shuffleEnabled) b.btnNpShuffle.setColorFilter(accentCol)
            if (pb.repeatMode != AuroraRepeatMode.OFF) b.btnNpRepeat.setColorFilter(accentCol)
        }

        paletteTransitionAnimator?.cancel()
        paletteTransitionAnimator = null

        if (!animate || !AuroraPersonalizationRuntime.areSystemAnimatorsEnabled(ctx)) {
            renderStep(
                topCol = palette.backdropTopColor,
                accentCol = palette.accentColor,
                controlCol = palette.controlSurfaceColor,
                onControlCol = palette.onControlColor
            )
            onComplete?.invoke()
            return
        }

        paletteTransitionAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 200L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                renderStep(
                    topCol = ColorUtils.blendARGB(fromTop, palette.backdropTopColor, f),
                    accentCol = ColorUtils.blendARGB(fromAccent, palette.accentColor, f),
                    controlCol = ColorUtils.blendARGB(fromControl, palette.controlSurfaceColor, f),
                    onControlCol = ColorUtils.blendARGB(fromOnControl, palette.onControlColor, f)
                )
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    onComplete?.invoke()
                }
            })
            start()
        }
    }

    private fun applyArtworkStyleAndSpin(
        style: NowPlayingArtworkStyle,
        isPlaying: Boolean,
        animationsEnabled: Boolean
    ) {
        if (_binding == null) return
        val density = resources.displayMetrics.density
        val artDp = resources.getDimension(R.dimen.aurora_np_artwork_size) / density
        val cornerPx = when (style) {
            NowPlayingArtworkStyle.VINYL_DISC -> (artDp / 2f) * density
            NowPlayingArtworkStyle.IMMERSIVE_SQUARE -> 6f * density
            NowPlayingArtworkStyle.ROUNDED_CARD ->
                viewModel.prefs.value.cornerStyle.cardRadiusDp.coerceAtLeast(18) * density
        }
        binding.npArtwork.shapeAppearanceModel = ShapeAppearanceModel.builder()
            .setAllCorners(CornerFamily.ROUNDED, cornerPx)
            .build()

        binding.npVinylHub.visibility = if (style == NowPlayingArtworkStyle.VINYL_DISC &&
            binding.npArtworkFrame.visibility == View.VISIBLE
        ) {
            View.VISIBLE
        } else {
            View.GONE
        }

        val shouldSpin = style == NowPlayingArtworkStyle.VINYL_DISC &&
            isPlaying &&
            AuroraPersonalizationRuntime.effectiveAnimationsEnabled(requireContext(), animationsEnabled)
        if (shouldSpin) {
            val anim = vinylSpinAnimator ?: ObjectAnimator.ofFloat(binding.npArtwork, View.ROTATION, 0f, 360f).apply {
                duration = 14_000L
                repeatCount = ObjectAnimator.INFINITE
                interpolator = LinearInterpolator()
            }.also { vinylSpinAnimator = it }
            if (!anim.isStarted) {
                anim.start()
            } else if (anim.isPaused) {
                anim.resume()
            }
        } else {
            vinylSpinAnimator?.let { anim ->
                if (anim.isStarted || anim.isRunning) anim.pause()
            }
            if (style != NowPlayingArtworkStyle.VINYL_DISC) {
                vinylSpinAnimator?.cancel()
                vinylSpinAnimator = null
                binding.npArtwork.rotation = 0f
            }
        }
    }

    @androidx.annotation.VisibleForTesting
    internal fun isVinylSpinRunningForTesting(): Boolean =
        vinylSpinAnimator?.let { (it.isStarted || it.isRunning) && !it.isPaused } == true

    override fun onDestroyView() {
        activeAudioSheet?.dismiss()
        activeAudioSheet = null
        artworkJob?.cancel()
        artworkJob = null
        paletteTransitionAnimator?.cancel()
        paletteTransitionAnimator = null
        trackTransitionAnimator?.cancel()
        trackTransitionAnimator = null
        vinylSpinAnimator?.cancel()
        vinylSpinAnimator = null
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val BALANCED_ARTWORK_PX = 240
    }
}
