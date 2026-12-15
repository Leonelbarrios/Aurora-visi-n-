package com.example.ui.control

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.core.FormatUtils
import com.example.databinding.SheetAuroraControlCenterBinding
import com.example.domain.model.AuroraRepeatMode
import com.example.domain.model.VideoItem
import com.example.gaming.AuroraEngineMode
import com.example.presentation.MainViewModel
import com.example.ui.common.AuroraHostNavigator
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.GlassDialog
import com.example.ui.glass.GlassSheet
import com.example.ui.video.VideoArtworkBinder
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * In-app AURORA Control Center inspired by iOS 26 Liquid Glass.
 * Operates strictly inside AURORA with zero invasive system permissions or One UI overlays.
 */
class AuroraControlCenterSheet : GlassSheet() {

    private var _binding: SheetAuroraControlCenterBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()

    private var updatingSliders = false
    private var lastPlaybackRenderKey: String? = null
    private var lastVideoQuickKey: String? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = SheetAuroraControlCenterBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val navigator = activity as? AuroraHostNavigator

        binding.ccBtnClose.setOnClickListener { dismiss() }
        binding.ccTrackHeader.setOnClickListener {
            dismiss()
            navigator?.openNowPlayingScreen()
        }
        binding.ccArtwork.setOnClickListener {
            dismiss()
            navigator?.openNowPlayingScreen()
        }

        binding.ccBtnPlayPause.setOnClickListener { viewModel.togglePlayPauseOrStart() }
        binding.ccBtnPrev.setOnClickListener { viewModel.previousTrack() }
        binding.ccBtnNext.setOnClickListener { viewModel.nextTrack() }

        binding.ccChipShuffle.setOnClickListener { viewModel.toggleShuffle() }
        binding.ccChipRepeat.setOnClickListener { viewModel.cycleRepeatMode() }
        binding.ccChipFavorite.setOnClickListener {
            val uri = viewModel.playbackState.value.currentTrack?.contentUri ?: return@setOnClickListener
            viewModel.toggleFavorite(uri)
        }

        binding.ccChipEq.setOnClickListener {
            dismiss()
            navigator?.openEqualizerScreen()
        }
        binding.ccChipTimer.setOnClickListener { showTimerPickerDialog() }

        binding.ccChipPremium.setOnClickListener { viewModel.setEngineMode(AuroraEngineMode.PREMIUM_MODE) }
        binding.ccChipBalanced.setOnClickListener { viewModel.setEngineMode(AuroraEngineMode.GAMING_BALANCED) }
        binding.ccChipExtreme.setOnClickListener { viewModel.setEngineMode(AuroraEngineMode.GAMING_EXTREME) }

        binding.ccSleep15.setOnClickListener { viewModel.startSleepTimer(15) }
        binding.ccSleep30.setOnClickListener { viewModel.startSleepTimer(30) }
        binding.ccSleep45.setOnClickListener { viewModel.startSleepTimer(45) }
        binding.ccSleep60.setOnClickListener { viewModel.startSleepTimer(60) }
        binding.ccSleepOff.setOnClickListener { viewModel.cancelSleepTimer() }

        binding.ccBtnLibrary.setOnClickListener {
            dismiss()
            navigator?.openLibraryScreen()
        }
        binding.ccBtnVideos.setOnClickListener {
            dismiss()
            navigator?.openVideosScreen()
        }
        binding.ccBtnSettings.setOnClickListener {
            dismiss()
            navigator?.openSettingsScreen()
        }
        binding.ccBtnPersonalize.setOnClickListener {
            dismiss()
            navigator?.openPersonalizationScreen()
        }

        binding.ccSliderVolume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && !updatingSliders) {
                    binding.ccVolumeValue.text = "${progress}%"
                    viewModel.setVolume(progress / 100f)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        // Slider range 0..40 maps cleanly to 60%..100% internal visual brightness
        binding.ccSliderBrightness.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && !updatingSliders) {
                    val pct = 60 + progress
                    binding.ccBrightnessValue.text = "${pct}%"
                    viewModel.setUiBrightness(pct / 100f)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        observeState()
    }

    private fun showTimerPickerDialog() {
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

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.engineSpec.collect { spec ->
                        val tier = AuroraGlassTier.fromEngineMode(spec.mode)
                        binding.ccPlaybackCard.glassTier = tier
                        binding.ccSlidersCard.glassTier = tier
                        binding.ccGamingCard.glassTier = tier
                        binding.ccChipEq.glassTier = tier
                        binding.ccChipTimer.glassTier = tier
                        binding.ccBtnLibrary.glassTier = tier
                        binding.ccBtnVideos.glassTier = tier
                        binding.ccBtnSettings.glassTier = tier
                        binding.ccBtnPersonalize.glassTier = tier
                        binding.ccBtnPlayPause.glassTier = tier
                        binding.ccBtnPrev.glassTier = tier
                        binding.ccBtnNext.glassTier = tier

                        binding.ccChipShuffle.glassTier = tier
                        binding.ccChipRepeat.glassTier = tier
                        binding.ccChipFavorite.glassTier = tier
                        binding.ccChipPremium.glassTier = tier
                        binding.ccChipBalanced.glassTier = tier
                        binding.ccChipExtreme.glassTier = tier
                        binding.ccSleep15.glassTier = tier
                        binding.ccSleep30.glassTier = tier
                        binding.ccSleep45.glassTier = tier
                        binding.ccSleep60.glassTier = tier
                        binding.ccSleepOff.glassTier = tier
                        binding.ccChipPremium.isSelected = spec.mode == AuroraEngineMode.PREMIUM_MODE
                        binding.ccChipBalanced.isSelected = spec.mode == AuroraEngineMode.GAMING_BALANCED
                        binding.ccChipExtreme.isSelected = spec.mode == AuroraEngineMode.GAMING_EXTREME

                        val pb = viewModel.playbackState.value
                        binding.ccArtwork.bindSingle(
                            trackUri = pb.currentTrack?.contentUri,
                            artworkUri = pb.currentTrack?.artworkUri,
                            artworkCache = viewModel.artworkCache,
                            allowArtwork = spec.artworkAllowed,
                            targetPx = 128
                        )
                        updateVideoQuickRow(
                            active = viewModel.activeVideoSummary.value,
                            continuable = viewModel.continueWatchingVideos.value,
                            allowArtwork = spec.artworkAllowed
                        )
                    }
                }

                launch {
                    viewModel.prefs.collect { prefs ->
                        updatingSliders = true
                        val pct = (prefs.uiBrightness * 100).toInt().coerceIn(60, 100)
                        binding.ccSliderBrightness.progress = pct - 60
                        binding.ccBrightnessValue.text = "${pct}%"
                        updatingSliders = false
                        binding.ccPlaybackCard.refreshPersonalization()
                        binding.ccSlidersCard.refreshPersonalization()
                        binding.ccGamingCard.refreshPersonalization()
                        binding.ccChipEq.refreshPersonalization()
                        binding.ccChipTimer.refreshPersonalization()
                        binding.ccBtnLibrary.refreshPersonalization()
                        binding.ccBtnVideos.refreshPersonalization()
                        binding.ccBtnSettings.refreshPersonalization()
                        binding.ccBtnPersonalize.refreshPersonalization()
                        binding.ccBtnPlayPause.refreshPersonalization()
                        binding.ccBtnPrev.refreshPersonalization()
                        binding.ccBtnNext.refreshPersonalization()
                        binding.ccChipShuffle.refreshPersonalization()
                        binding.ccChipRepeat.refreshPersonalization()
                        binding.ccChipFavorite.refreshPersonalization()
                        binding.ccChipPremium.refreshPersonalization()
                        binding.ccChipBalanced.refreshPersonalization()
                        binding.ccChipExtreme.refreshPersonalization()
                        binding.ccSleep15.refreshPersonalization()
                        binding.ccSleep30.refreshPersonalization()
                        binding.ccSleep45.refreshPersonalization()
                        binding.ccSleep60.refreshPersonalization()
                        binding.ccSleepOff.refreshPersonalization()
                    }
                }

                launch {
                    viewModel.playbackState.collect { pb ->
                        val track = pb.currentTrack
                        val allowArt = viewModel.engineSpec.value.artworkAllowed
                        val isFav = track != null && track.contentUri in viewModel.favoriteUris.value
                        val volPct = (pb.volume * 100).toInt().coerceIn(0, 100)
                        val key = "${track?.contentUri}|${track?.artworkUri}|${pb.isPlaying}|${pb.shuffleEnabled}|${pb.repeatMode}|$isFav|$volPct|$allowArt"
                        if (lastPlaybackRenderKey != key) {
                            lastPlaybackRenderKey = key
                            binding.ccTrackTitle.text = track?.title ?: "Sin pista activa"
                            binding.ccTrackArtist.text = track?.let { "${it.artist} · ${it.album}" }
                                ?: "Toca para abrir reproductor"
                            binding.ccArtwork.bindSingle(
                                trackUri = track?.contentUri,
                                artworkUri = track?.artworkUri,
                                artworkCache = viewModel.artworkCache,
                                allowArtwork = allowArt,
                                targetPx = 128
                            )
                            binding.ccBtnPlayPause.setImageResource(
                                if (pb.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
                            )
                            binding.ccBtnPlayPause.isSelected = pb.isPlaying

                            binding.ccChipShuffle.isSelected = pb.shuffleEnabled
                            binding.ccChipRepeat.isSelected = pb.repeatMode != AuroraRepeatMode.OFF
                            binding.ccChipRepeat.setLabel(
                                when (pb.repeatMode) {
                                    AuroraRepeatMode.OFF -> "Repetir"
                                    AuroraRepeatMode.ALL -> "Repetir todo"
                                    AuroraRepeatMode.ONE -> "Repetir 1"
                                }
                            )

                            binding.ccChipFavorite.isSelected = isFav
                            binding.ccChipFavorite.setIcon(
                                if (isFav) R.drawable.ic_favorite else R.drawable.ic_favorite_border
                            )

                            updatingSliders = true
                            binding.ccSliderVolume.progress = volPct
                            binding.ccVolumeValue.text = "${volPct}%"
                            updatingSliders = false
                        }

                        val remaining = pb.sleepTimerRemainingMs
                        binding.ccSleepStatus.text = when {
                            pb.sleepAfterCurrentTrack -> "Se detendrá al terminar pista"
                            remaining > 0L -> "Apagado en ${FormatUtils.formatDuration(remaining)}"
                            else -> "Temporizador"
                        }
                        binding.ccChipTimer.setText(
                            when {
                                pb.sleepAfterCurrentTrack -> "Fin pista"
                                remaining > 0L -> FormatUtils.formatDuration(remaining)
                                else -> "Temporizador"
                            }
                        )
                        binding.ccSleepOff.isSelected = remaining == 0L && !pb.sleepAfterCurrentTrack
                        binding.ccSleep15.isSelected = remaining in 1L..900_000L
                        binding.ccSleep30.isSelected = remaining in 900_001L..1_800_000L
                        binding.ccSleep45.isSelected = remaining in 1_800_001L..2_700_000L
                        binding.ccSleep60.isSelected = remaining > 2_700_000L
                    }
                }

                launch {
                    viewModel.favoriteUris.collect { favs ->
                        val uri = viewModel.playbackState.value.currentTrack?.contentUri
                        val isFav = uri != null && uri in favs
                        binding.ccChipFavorite.isSelected = isFav
                        binding.ccChipFavorite.setIcon(
                            if (isFav) R.drawable.ic_favorite else R.drawable.ic_favorite_border
                        )
                    }
                }

                launch {
                    combine(
                        viewModel.activeVideoSummary,
                        viewModel.continueWatchingVideos
                    ) { active, continuable ->
                        active to continuable
                    }.collect { (active, continuable) ->
                        updateVideoQuickRow(
                            active = active,
                            continuable = continuable,
                            allowArtwork = viewModel.engineSpec.value.artworkAllowed
                        )
                    }
                }
            }
        }
    }

    private fun updateVideoQuickRow(
        active: com.example.domain.model.ActiveVideoSummary?,
        continuable: List<VideoItem>,
        allowArtwork: Boolean
    ) {
        val navigator = activity as? AuroraHostNavigator
        if (active != null) {
            val matched = viewModel.allVideos.value.firstOrNull { it.contentUri == active.contentUri }
                ?: VideoItem(
                    id = active.contentUri.hashCode().toLong(),
                    contentUri = active.contentUri,
                    title = active.title,
                    displayName = active.title,
                    durationMs = active.durationMs,
                    sizeBytes = 0L,
                    lastPositionMs = active.positionMs
                )
            binding.ccVideoDivider.visibility = View.VISIBLE
            binding.ccVideoQuickRow.visibility = View.VISIBLE
            binding.ccVideoQuickTitle.text = active.title
            val posText = FormatUtils.formatDuration(active.positionMs.coerceAtLeast(0L))
            binding.ccVideoQuickSubtitle.text =
                if (active.isPlaying) "Vídeo activo · $posText" else "Vídeo en pausa · $posText"
            val thumbKey = "active|${matched.contentUri}|$allowArtwork"
            if (lastVideoQuickKey != thumbKey) {
                lastVideoQuickKey = thumbKey
                VideoArtworkBinder.bind(
                    imageView = binding.ccVideoQuickThumb,
                    videoUri = matched.contentUri,
                    artworkCache = viewModel.artworkCache,
                    allowArtwork = allowArtwork,
                    targetWidthPx = 120,
                    targetHeightPx = 80
                )
            }
            binding.ccVideoQuickRow.setOnClickListener {
                dismiss()
                navigator?.openVideoPlayer(matched, startFromBeginning = false)
            }
            return
        }

        val nextResume = continuable.firstOrNull()
        if (nextResume != null) {
            binding.ccVideoDivider.visibility = View.VISIBLE
            binding.ccVideoQuickRow.visibility = View.VISIBLE
            binding.ccVideoQuickTitle.text = nextResume.title
            binding.ccVideoQuickSubtitle.text =
                "Continuar viendo · ${FormatUtils.formatDuration(nextResume.lastPositionMs)}"
            val thumbKey = "resume|${nextResume.contentUri}|$allowArtwork"
            if (lastVideoQuickKey != thumbKey) {
                lastVideoQuickKey = thumbKey
                VideoArtworkBinder.bind(
                    imageView = binding.ccVideoQuickThumb,
                    videoUri = nextResume.contentUri,
                    artworkCache = viewModel.artworkCache,
                    allowArtwork = allowArtwork,
                    targetWidthPx = 120,
                    targetHeightPx = 80
                )
            }
            binding.ccVideoQuickRow.setOnClickListener {
                dismiss()
                navigator?.openVideoPlayer(nextResume, startFromBeginning = false)
            }
        } else {
            lastVideoQuickKey = null
            binding.ccVideoDivider.visibility = View.GONE
            binding.ccVideoQuickRow.visibility = View.GONE
            binding.ccVideoQuickRow.setOnClickListener(null)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "aurora_control_center"
    }
}
