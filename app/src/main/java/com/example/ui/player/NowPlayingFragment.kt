package com.example.ui.player

import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.PopupMenu
import android.widget.SeekBar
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
import com.example.gaming.AuroraEngineMode
import com.example.presentation.MainViewModel
import com.example.ui.common.ArtworkBinder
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
    private var lastPlaybackMetaKey: String? = null
    private var lastNonZeroVolume: Float = 1f
    private var vinylSpinAnimator: ObjectAnimator? = null
    private var artworkJob: Job? = null
    private var activeAudioSheet: BottomSheetDialog? = null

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
        binding.btnNpQueue.setOnClickListener {
            QueueBottomSheetDialogFragment().show(childFragmentManager, "aurora_queue")
        }

        binding.btnNpPlayPause.setOnClickListener {
            val pb = viewModel.playbackState.value
            if (pb.currentTrack == null && viewModel.allTracks.value.isNotEmpty()) {
                viewModel.playTracks(viewModel.allTracks.value, 0)
            } else {
                viewModel.togglePlayPause()
            }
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

        binding.npTimeRemaining.setOnClickListener {
            showTotalDuration = !showTotalDuration
            val pb = viewModel.playbackState.value
            binding.npTimeRemaining.text = formatTimeEndLabel(pb.positionMs, pb.durationMs)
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
                    val target = (dur * progress) / 1000L
                    binding.npTimeElapsed.text = FormatUtils.formatDuration(target)
                    binding.npTimeRemaining.text = formatTimeEndLabel(target, dur)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isSeeking = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isSeeking = false
                val dur = viewModel.playbackState.value.durationMs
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

        // Swipe down on drag handle / top bar to minimize without stealing child taps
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

        applyDefaultArtworkAura(AuroraThemeColors.resolve(requireContext(), R.attr.auroraColorAccent, R.color.aurora_electric_blue))
        observeState()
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
                menu.add(0, 6, 2, "Ir al álbum")
                menu.add(0, 7, 3, "Ir al artista")
                menu.add(0, 3, 4, "Información")
            }
            menu.add(0, 8, 5, "Volumen y velocidad")
            menu.add(0, 4, 6, "Ir a Biblioteca")
            menu.add(0, 5, 7, "Centro de Control AURORA")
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
                        if (track != null) navigator?.openLibraryAlbumGroup(track.album)
                        true
                    }
                    7 -> {
                        if (track != null) navigator?.openLibraryArtistGroup(track.artist)
                        true
                    }
                    8 -> {
                        showQuickAudioSheet(navigator)
                        true
                    }
                    else -> false
                }
            }
            show()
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

                        applyArtworkStyleAndSpin(
                            style = viewModel.prefs.value.artworkStyle,
                            isPlaying = viewModel.playbackState.value.isPlaying,
                            animationsEnabled = spec.animationsEnabled
                        )

                        AuroraPersonalizationRuntime.applyBackdrop(
                            binding.nowPlayingRoot,
                            spec.mode,
                            viewModel.prefs.value.backdropStyle
                        )
                    }
                }

                launch {
                    viewModel.prefs.collect { prefs ->
                        applyArtworkStyleAndSpin(
                            style = prefs.artworkStyle,
                            isPlaying = viewModel.playbackState.value.isPlaying,
                            animationsEnabled = viewModel.engineSpec.value.animationsEnabled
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
                        binding.btnNpQueue.refreshPersonalization()
                        if (!viewModel.engineSpec.value.dynamicArtworkColors || lastLoadedArtKey == null) {
                            AuroraPersonalizationRuntime.applyBackdrop(
                                binding.nowPlayingRoot,
                                viewModel.engineSpec.value.mode,
                                prefs.backdropStyle
                            )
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
                        val metaKey = "${track?.contentUri}|${track?.artworkUri}|${pb.isPlaying}|${pb.isBuffering}|" +
                            "${pb.shuffleEnabled}|${pb.repeatMode}|${pb.playbackSpeed}|${pb.queue.size}|" +
                            "${pb.currentIndex}|$eqActive|$isFav|$volPct|${spec.mode}|${viewModel.prefs.value.artworkStyle}"

                        if (lastPlaybackMetaKey != metaKey) {
                            lastPlaybackMetaKey = metaKey
                            binding.npTitle.text = track?.title ?: "Sin pista activa"
                            binding.npArtistAlbum.text = if (track != null) {
                                "${track.artist} · ${track.album}"
                            } else {
                                "Selecciona música de tu biblioteca"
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

                            binding.btnNpShuffle.setColorFilter(
                                AuroraThemeColors.resolve(
                                    requireContext(),
                                    if (pb.shuffleEnabled) R.attr.auroraColorAccent else R.attr.auroraColorTextSecondary,
                                    if (pb.shuffleEnabled) R.color.aurora_ice_cyan else R.color.aurora_muted_silver
                                )
                            )
                            val repeatIcon = if (pb.repeatMode == AuroraRepeatMode.ONE) {
                                R.drawable.ic_repeat_one
                            } else {
                                R.drawable.ic_repeat
                            }
                            binding.btnNpRepeat.setImageResource(repeatIcon)
                            binding.btnNpRepeat.setColorFilter(
                                AuroraThemeColors.resolve(
                                    requireContext(),
                                    if (pb.repeatMode == AuroraRepeatMode.OFF) R.attr.auroraColorTextSecondary else R.attr.auroraColorAccent,
                                    if (pb.repeatMode == AuroraRepeatMode.OFF) R.color.aurora_muted_silver else R.color.aurora_ice_cyan
                                )
                            )

                            if (pb.volume > 0.02f) {
                                lastNonZeroVolume = pb.volume
                            }
                            binding.btnNpAudio.alpha = if (volPct == 0) 0.55f else 1f
                            binding.btnNpAudio.contentDescription = "Volumen y velocidad ($volPct%)"

                            binding.btnNpFavorite.isSelected = isFav
                            binding.btnNpFavorite.setImageResource(
                                if (isFav) R.drawable.ic_favorite else R.drawable.ic_favorite_border
                            )

                            applyArtworkStyleAndSpin(
                                style = viewModel.prefs.value.artworkStyle,
                                isPlaying = pb.isPlaying,
                                animationsEnabled = spec.animationsEnabled
                            )
                            updateArtworkAndAccent(track?.contentUri, track?.artworkUri)
                        }

                        if (!isSeeking) {
                            val dur = pb.durationMs.coerceAtLeast(1L)
                            binding.npSeekbar.progress = ((pb.positionMs * 1000L) / dur).toInt().coerceIn(0, 1000)
                            binding.npTimeElapsed.text = FormatUtils.formatDuration(pb.positionMs)
                            binding.npTimeRemaining.text = formatTimeEndLabel(pb.positionMs, pb.durationMs)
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
            }
        }
    }

    private fun formatTimeEndLabel(positionMs: Long, durationMs: Long): String {
        return if (showTotalDuration) {
            FormatUtils.formatDuration(durationMs.coerceAtLeast(0L))
        } else {
            val rem = (durationMs - positionMs).coerceAtLeast(0L)
            "-${FormatUtils.formatDuration(rem)}"
        }
    }

    private fun updateFormatBadge(
        track: com.example.domain.model.Track?,
        isBuffering: Boolean,
        queueSize: Int,
        currentIndex: Int,
        eqActive: Boolean
    ) {
        binding.npFormatBadge.text = if (track != null) {
            val mimeShort = track.mimeType.substringAfter("/", "AUDIO").uppercase()
            val origin = if (track.isSafSource) "SAF" else "LOCAL"
            val dspTag = if (eqActive) "EQ ON" else "DSP DIRECTO"
            val queueSuffix = if (queueSize > 1) " · ${currentIndex + 1}/$queueSize" else ""
            if (isBuffering) {
                "$mimeShort · CARGANDO…$queueSuffix"
            } else {
                "$mimeShort · $origin · $dspTag$queueSuffix"
            }
        } else {
            if (eqActive) "OFFLINE · EQ ON" else "OFFLINE · DSP DIRECTO"
        }
    }

    private fun applyDefaultArtworkAura(accentColor: Int) {
        if (_binding == null) return
        val auraDensity = resources.displayMetrics.density
        val glowCore = ColorUtils.setAlphaComponent(accentColor, 0x4A)
        val glowMid = ColorUtils.setAlphaComponent(accentColor, 0x16)
        binding.npArtworkAura.background = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = 138f * auraDensity
            colors = intArrayOf(glowCore, glowMid, Color.TRANSPARENT)
        }
    }

    private fun updateArtworkAndAccent(trackUri: String?, artworkUri: String?) {
        val spec = viewModel.engineSpec.value
        val defaultAccent = AuroraThemeColors.resolve(
            requireContext(),
            R.attr.auroraColorAccent,
            R.color.aurora_electric_blue
        )
        if (!spec.artworkAllowed || trackUri == null) {
            artworkJob?.cancel()
            artworkJob = null
            lastLoadedArtKey = null
            binding.npArtwork.setImageResource(R.drawable.img_aurora_cover)
            applyDefaultArtworkAura(defaultAccent)
            return
        }
        val key = "${trackUri}_${spec.mode}"
        if (lastLoadedArtKey == key) return
        lastLoadedArtKey = key

        artworkJob?.cancel()
        artworkJob = viewLifecycleOwner.lifecycleScope.launch {
            val bitmap = viewModel.artworkCache.loadThumbnail(trackUri, artworkUri, 320)
            if (_binding == null || lastLoadedArtKey != key) return@launch
            if (bitmap != null && !bitmap.isRecycled) {
                binding.npArtwork.setImageBitmap(bitmap)
                val extracted = if (spec.dynamicArtworkColors) {
                    viewModel.artworkCache.extractAccentArgb(bitmap)
                } else null
                if (extracted != null && _binding != null && lastLoadedArtKey == key) {
                    applyDefaultArtworkAura(extracted)
                    val canvasBase = AuroraThemeColors.resolve(
                        requireContext(),
                        R.attr.auroraColorCanvas,
                        R.color.aurora_obsidian
                    )
                    binding.nowPlayingRoot.background = GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(extracted, canvasBase)
                    )
                } else {
                    applyDefaultArtworkAura(defaultAccent)
                }
            } else {
                binding.npArtwork.setImageResource(R.drawable.img_aurora_cover)
                applyDefaultArtworkAura(defaultAccent)
                AuroraPersonalizationRuntime.applyBackdrop(
                    binding.nowPlayingRoot,
                    spec.mode,
                    viewModel.prefs.value.backdropStyle
                )
            }
        }
    }

    private fun applyArtworkStyleAndSpin(
        style: NowPlayingArtworkStyle,
        isPlaying: Boolean,
        animationsEnabled: Boolean
    ) {
        if (_binding == null) return
        val density = resources.displayMetrics.density
        val cornerPx = when (style) {
            NowPlayingArtworkStyle.VINYL_DISC -> 124f * density
            NowPlayingArtworkStyle.IMMERSIVE_SQUARE -> 6f * density
            NowPlayingArtworkStyle.ROUNDED_CARD ->
                viewModel.prefs.value.cornerStyle.cardRadiusDp.coerceAtLeast(18) * density
        }
        binding.npArtwork.shapeAppearanceModel = ShapeAppearanceModel.builder()
            .setAllCorners(CornerFamily.ROUNDED, cornerPx)
            .build()

        val shouldSpin = style == NowPlayingArtworkStyle.VINYL_DISC && isPlaying && animationsEnabled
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
                if (anim.isRunning) anim.pause()
            }
            if (style != NowPlayingArtworkStyle.VINYL_DISC) {
                vinylSpinAnimator?.cancel()
                vinylSpinAnimator = null
                binding.npArtwork.rotation = 0f
            }
        }
    }

    override fun onDestroyView() {
        activeAudioSheet?.dismiss()
        activeAudioSheet = null
        artworkJob?.cancel()
        artworkJob = null
        vinylSpinAnimator?.cancel()
        vinylSpinAnimator = null
        super.onDestroyView()
        _binding = null
    }
}
