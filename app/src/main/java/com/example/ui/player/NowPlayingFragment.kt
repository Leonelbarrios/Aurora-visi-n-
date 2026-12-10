package com.example.ui.player

import android.annotation.SuppressLint
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import android.widget.SeekBar
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.core.FormatUtils
import com.example.databinding.FragmentNowPlayingBinding
import com.example.domain.model.AuroraRepeatMode
import com.example.gaming.AuroraEngineMode
import com.example.presentation.MainViewModel
import com.example.ui.common.AuroraThemeColors
import com.example.ui.common.ArtworkBinder
import com.example.ui.common.AuroraHostNavigator
import com.example.ui.common.setTintColor
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.GlassDialog
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import kotlin.math.abs

class NowPlayingFragment : Fragment() {

    private var _binding: FragmentNowPlayingBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()

    private var isSeeking = false
    private var showTotalDuration = false
    private var lastLoadedArtKey: String? = null
    private var lastNonZeroVolume: Float = 1f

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
        binding.btnNpTimer.setOnClickListener { showTimerDialog() }
        binding.btnNpQueue.setOnClickListener {
            QueueBottomSheetDialogFragment().show(childFragmentManager, "aurora_queue")
        }
        binding.btnNpGamingQuick.setOnClickListener { viewModel.toggleQuickGamingMode() }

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
        binding.npVolumeIcon.setOnClickListener {
            val currentVol = viewModel.playbackState.value.volume
            if (currentVol > 0.02f) {
                lastNonZeroVolume = currentVol
                viewModel.setVolume(0f)
            } else {
                viewModel.setVolume(lastNonZeroVolume.coerceIn(0.2f, 1f))
            }
        }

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

        binding.npVolumeSeekbar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                binding.npVolumeValue.text = "${progress}%"
                if (fromUser) {
                    viewModel.setVolume(progress / 100f)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        val swipeDetector = GestureDetector(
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
                    } else if (dy > 140f && abs(dy) > abs(dx)) {
                        navigator?.navigateBack()
                        true
                    } else {
                        false
                    }
                }
            }
        )
        binding.npArtwork.setOnTouchListener { _, event -> swipeDetector.onTouchEvent(event) }

        observeState()
    }

    private fun showTimerDialog() {
        val labels = arrayOf("15 minutos", "30 minutos", "45 minutos", "60 minutos", "Desactivar")
        val mins = intArrayOf(15, 30, 45, 60, 0)
        GlassDialog.builder(requireContext())
            .setTitle("Temporizador de apagado")
            .setItems(labels) { _, which ->
                val m = mins[which]
                if (m > 0) viewModel.startSleepTimer(m) else viewModel.cancelSleepTimer()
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
            menu.add(0, 4, 5, "Ir a Biblioteca")
            menu.add(0, 5, 6, "Centro de Control Aurora")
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
                        binding.btnNpGamingQuick.glassTier = tier
                        binding.btnNpGamingQuick.isSelected = spec.mode != AuroraEngineMode.PREMIUM_MODE
                        binding.btnNpGamingQuick.setLabel(
                            when (spec.mode) {
                                AuroraEngineMode.PREMIUM_MODE -> "Premium"
                                AuroraEngineMode.GAMING_BALANCED -> "Equilibrado"
                                AuroraEngineMode.GAMING_EXTREME -> "Extremo"
                            }
                        )
                        binding.btnNpClose.glassTier = tier
                        binding.btnNpControlCenter.glassTier = tier
                        binding.btnNpEq.glassTier = tier
                        binding.btnNpTimer.glassTier = tier
                        binding.btnNpQueue.glassTier = tier
                        binding.btnNpFavorite.glassTier = tier
                        binding.btnNpPrev.glassTier = tier
                        binding.btnNpNext.glassTier = tier
                        binding.npVolumeCard.glassTier = tier

                        val secondaryVis = if (spec.fullControlsVisible) View.VISIBLE else View.GONE
                        binding.btnNpShuffle.visibility = secondaryVis
                        binding.btnNpRepeat.visibility = secondaryVis
                        binding.btnNpEq.visibility = secondaryVis
                        binding.btnNpTimer.visibility = secondaryVis
                        binding.npVolumeCard.visibility = secondaryVis
                        binding.npArtwork.visibility =
                            if (spec.artworkAllowed) View.VISIBLE else View.GONE

                        if (spec.mode == AuroraEngineMode.GAMING_EXTREME) {
                            binding.nowPlayingRoot.setBackgroundColor(
                                AuroraThemeColors.resolve(
                                    requireContext(),
                                    R.attr.auroraColorCanvas,
                                    R.color.aurora_obsidian
                                )
                            )
                        } else if (!spec.dynamicArtworkColors) {
                            binding.nowPlayingRoot.setBackgroundResource(R.drawable.bg_aurora_backdrop)
                        }
                    }
                }

                launch {
                    viewModel.playbackState.collect { pb ->
                        val track = pb.currentTrack
                        val eqActive = viewModel.eqState.value.enabled &&
                            viewModel.engineSpec.value.mode != AuroraEngineMode.GAMING_EXTREME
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

                        if (!isSeeking) {
                            val dur = pb.durationMs.coerceAtLeast(1L)
                            binding.npSeekbar.progress = ((pb.positionMs * 1000L) / dur).toInt().coerceIn(0, 1000)
                            binding.npTimeElapsed.text = FormatUtils.formatDuration(pb.positionMs)
                            binding.npTimeRemaining.text = formatTimeEndLabel(pb.positionMs, pb.durationMs)
                        }
                        if (pb.volume > 0.02f) {
                            lastNonZeroVolume = pb.volume
                        }
                        val volPct = (pb.volume * 100).toInt().coerceIn(0, 100)
                        binding.npVolumeSeekbar.progress = volPct
                        binding.npVolumeValue.text = "${volPct}%"
                        binding.npVolumeIcon.alpha = if (volPct == 0) 0.45f else 1f

                        if (pb.sleepTimerRemainingMs > 0L) {
                            binding.npSleepBadge.visibility = View.VISIBLE
                            binding.npSleepBadge.text =
                                "Apagado: ${FormatUtils.formatDuration(pb.sleepTimerRemainingMs)}"
                            binding.btnNpTimer.setText(FormatUtils.formatDuration(pb.sleepTimerRemainingMs))
                        } else {
                            binding.npSleepBadge.visibility = View.GONE
                            binding.btnNpTimer.setText("Apagado")
                        }

                        val isFav = track != null && track.contentUri in viewModel.favoriteUris.value
                        binding.btnNpFavorite.isSelected = isFav
                        binding.btnNpFavorite.setImageResource(
                            if (isFav) R.drawable.ic_favorite else R.drawable.ic_favorite_border
                        )

                        updateArtworkAndAccent(track?.contentUri, track?.artworkUri)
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

    private fun updateArtworkAndAccent(trackUri: String?, artworkUri: String?) {
        val spec = viewModel.engineSpec.value
        if (!spec.artworkAllowed || trackUri == null) {
            lastLoadedArtKey = null
            binding.npArtwork.setImageResource(R.drawable.img_aurora_cover)
            return
        }
        val key = "${trackUri}_${spec.mode}"
        if (lastLoadedArtKey == key) return
        lastLoadedArtKey = key

        viewLifecycleOwner.lifecycleScope.launch {
            val bitmap = viewModel.artworkCache.loadThumbnail(trackUri, artworkUri, 320)
            if (_binding == null) return@launch
            if (bitmap != null && !bitmap.isRecycled) {
                binding.npArtwork.setImageBitmap(bitmap)
                if (spec.dynamicArtworkColors) {
                    val accent = viewModel.artworkCache.extractAccentArgb(bitmap)
                    if (accent != null && _binding != null) {
                        val canvasBase = AuroraThemeColors.resolve(
                            requireContext(),
                            R.attr.auroraColorCanvas,
                            R.color.aurora_obsidian
                        )
                        val gradient = GradientDrawable(
                            GradientDrawable.Orientation.TOP_BOTTOM,
                            intArrayOf(accent, canvasBase)
                        )
                        binding.nowPlayingRoot.background = gradient
                    }
                }
            } else {
                binding.npArtwork.setImageResource(R.drawable.img_aurora_cover)
                binding.nowPlayingRoot.setBackgroundResource(R.drawable.bg_aurora_backdrop)
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
