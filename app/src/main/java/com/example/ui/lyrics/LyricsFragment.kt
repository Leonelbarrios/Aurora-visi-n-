package com.example.ui.lyrics

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import com.example.R
import com.example.core.FormatUtils
import com.example.databinding.FragmentLyricsBinding
import com.example.lyrics.LrcParser
import com.example.lyrics.LyricsDocument
import com.example.presentation.MainViewModel
import com.example.ui.common.AuroraHostNavigator
import com.example.ui.common.AuroraPersonalizationRuntime
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.GlassDialog
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch

/**
 * Full offline Lyrics screen strictly synchronized to Media3 `MainViewModel.playbackState`.
 * - Zero independent timers
 * - Zero second ExoPlayer / MediaController
 * - Stops collecting automatically when view stops (`repeatOnLifecycle(STARTED)`)
 */
class LyricsFragment : Fragment() {

    private var _binding: FragmentLyricsBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()

    private lateinit var adapter: LyricsAdapter
    private var currentDoc: LyricsDocument = LyricsDocument.empty()
    private var lastLoadedTrackKey: String? = null
    private var lastActiveIndex: Int = -1
    private var isExpandedMode: Boolean = false

    private val openLrcLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val track = viewModel.playbackState.value.currentTrack ?: return@registerForActivityResult
        runCatching {
            requireContext().contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        viewModel.attachManualLyricsForTrack(track.contentUri, uri.toString())
        Snackbar.make(binding.root, getString(R.string.lyrics_attached_feedback), Snackbar.LENGTH_SHORT).show()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentLyricsBinding.inflate(inflater, container, false)
        isExpandedMode = savedInstanceState?.getBoolean(STATE_EXPANDED_MODE) ?: false
        return binding.root
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_EXPANDED_MODE, isExpandedMode)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val navigator = activity as? AuroraHostNavigator

        adapter = LyricsAdapter { line ->
            val targetMs = line.timeMs ?: return@LyricsAdapter
            viewModel.seekTo(targetMs)
        }
        binding.rvLyricsLines.layoutManager = LinearLayoutManager(requireContext())
        binding.rvLyricsLines.adapter = adapter
        binding.rvLyricsLines.itemAnimator = null

        binding.btnLyricsBack.setOnClickListener { navigator?.navigateBack() }
        binding.btnLyricsSourceInfo.setOnClickListener { showSourceInfoDialog() }
        binding.btnLyricsExpandMode.setOnClickListener {
            isExpandedMode = !isExpandedMode
            applyExpandedMode()
        }

        binding.btnLyricsFontDec.setOnClickListener {
            val next = (viewModel.prefs.value.lyricsTextScale - 0.1f).coerceIn(0.85f, 1.45f)
            viewModel.setLyricsTextScale(next)
        }
        binding.btnLyricsFontInc.setOnClickListener {
            val next = (viewModel.prefs.value.lyricsTextScale + 0.1f).coerceIn(0.85f, 1.45f)
            viewModel.setLyricsTextScale(next)
        }

        val launchPicker = View.OnClickListener {
            if (viewModel.playbackState.value.currentTrack == null) {
                Snackbar.make(binding.root, getString(R.string.lyrics_no_track), Snackbar.LENGTH_SHORT).show()
            } else {
                openLrcLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*"))
            }
        }
        binding.btnLyricsAttachLrc.setOnClickListener(launchPicker)
        binding.btnLyricsEmptyPick.setOnClickListener(launchPicker)

        binding.btnLyricsPrev.setOnClickListener { viewModel.previousTrack() }
        binding.btnLyricsPlayPause.setOnClickListener { viewModel.togglePlayPauseOrStart() }
        binding.btnLyricsNext.setOnClickListener { viewModel.nextTrack() }

        applyExpandedMode()
        observeState()
    }

    private fun applyExpandedMode() {
        binding.lyricsToolbar.visibility = if (isExpandedMode) View.GONE else View.VISIBLE
        binding.lyricsTransportBar.visibility = if (isExpandedMode) View.GONE else View.VISIBLE
        binding.btnLyricsExpandMode.alpha = if (isExpandedMode) 1.0f else 0.78f
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.engineSpec.collect { spec ->
                        val tier = AuroraGlassTier.fromEngineMode(spec.mode)
                        binding.btnLyricsBack.glassTier = tier
                        binding.btnLyricsSourceInfo.glassTier = tier
                        binding.btnLyricsExpandMode.glassTier = tier
                        binding.btnLyricsAttachLrc.glassTier = tier
                        binding.btnLyricsEmptyPick.glassTier = tier
                        AuroraPersonalizationRuntime.applyBackdrop(
                            binding.lyricsRoot,
                            spec.mode,
                            viewModel.prefs.value.backdropStyle
                        )
                    }
                }

                launch {
                    viewModel.prefs.collect { prefs ->
                        adapter.setTextScale(prefs.lyricsTextScale)
                        AuroraPersonalizationRuntime.applyBackdrop(
                            binding.lyricsRoot,
                            viewModel.engineSpec.value.mode,
                            prefs.backdropStyle
                        )
                    }
                }

                launch {
                    viewModel.lyricsLoading.collect { loading ->
                        binding.lyricsLoading.visibility = if (loading) View.VISIBLE else View.GONE
                    }
                }

                launch {
                    viewModel.currentLyrics.collect { doc ->
                        currentDoc = doc
                        renderLyricsDocument(doc)
                        syncActiveLine(viewModel.playbackState.value.positionMs)
                    }
                }

                launch {
                    viewModel.playbackState.collect { pb ->
                        val track = pb.currentTrack
                        if (track == null) {
                            binding.lyricsTrackTitle.text = getString(R.string.lyrics_title)
                            binding.lyricsTrackArtist.text = getString(R.string.lyrics_no_track)
                            lastLoadedTrackKey = null
                        } else {
                            binding.lyricsTrackTitle.text = track.title
                            binding.lyricsTrackArtist.text = track.artist
                            val manualMapKey = viewModel.prefs.value.manualLyricsUris[track.contentUri].orEmpty()
                            val loadKey = "${track.contentUri}|$manualMapKey"
                            if (lastLoadedTrackKey != loadKey) {
                                lastLoadedTrackKey = loadKey
                                lastActiveIndex = -1
                                viewModel.ensureLyricsLoaded(track)
                            }
                        }

                        binding.lyricsTimeElapsed.text = FormatUtils.formatDuration(pb.positionMs.coerceAtLeast(0L))
                        binding.lyricsTimeDuration.text = if (pb.durationMs > 0L) {
                            FormatUtils.formatDuration(pb.durationMs)
                        } else {
                            getString(R.string.np_unknown_duration)
                        }
                        binding.btnLyricsPlayPause.setImageResource(
                            if (pb.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
                        )
                        binding.btnLyricsPlayPause.contentDescription = getString(
                            if (pb.isPlaying) R.string.np_cd_pause else R.string.np_cd_play
                        )

                        syncActiveLine(pb.positionMs)
                    }
                }
            }
        }
    }

    private fun renderLyricsDocument(doc: LyricsDocument) {
        if (doc.isEmpty) {
            binding.rvLyricsLines.visibility = View.GONE
            binding.lyricsEmptyState.visibility = View.VISIBLE
            binding.lyricsNoticeBanner.visibility = View.GONE
            binding.lyricsSourceBadge.text = getString(R.string.lyrics_status_none)
            binding.lyricsEmptyDesc.text = doc.errorNote ?: getString(R.string.lyrics_empty_desc)
            adapter.submitLyrics(emptyList(), synced = false)
            return
        }

        binding.lyricsEmptyState.visibility = View.GONE
        binding.rvLyricsLines.visibility = View.VISIBLE
        adapter.submitLyrics(doc.lines, synced = doc.isSynced)
        adapter.setShowTimestamps(doc.isSynced)
        binding.lyricsSourceBadge.text = if (doc.isSynced) {
            getString(R.string.lyrics_status_synced, doc.sourceLabel)
        } else {
            getString(R.string.lyrics_status_unsynced, doc.sourceLabel)
        }

        when {
            !doc.isSynced -> {
                binding.lyricsNoticeBanner.visibility = View.VISIBLE
                binding.lyricsNoticeBanner.text = getString(R.string.lyrics_unsynced_banner)
            }
            !doc.errorNote.isNullOrBlank() -> {
                binding.lyricsNoticeBanner.visibility = View.VISIBLE
                binding.lyricsNoticeBanner.text = doc.errorNote
            }
            else -> {
                binding.lyricsNoticeBanner.visibility = View.GONE
            }
        }
    }

    private fun syncActiveLine(positionMs: Long) {
        if (!currentDoc.isSynced || currentDoc.isEmpty) return
        val activeIdx = LrcParser.findActiveLineIndex(
            lines = currentDoc.lines,
            positionMs = positionMs,
            offsetMs = currentDoc.metadata.offsetMs
        )
        if (activeIdx == lastActiveIndex) return
        lastActiveIndex = activeIdx
        adapter.setActiveIndex(activeIdx)
        if (activeIdx in currentDoc.lines.indices) {
            scrollLineToCenter(activeIdx)
        }
    }

    private fun scrollLineToCenter(position: Int) {
        val lm = binding.rvLyricsLines.layoutManager as? LinearLayoutManager ?: return
        val animate = viewModel.engineSpec.value.animationsEnabled &&
            AuroraPersonalizationRuntime.areSystemAnimatorsEnabled(requireContext())
        if (animate) {
            val scroller = object : LinearSmoothScroller(requireContext()) {
                override fun calculateDtToFit(
                    viewStart: Int,
                    viewEnd: Int,
                    boxStart: Int,
                    boxEnd: Int,
                    snapPreference: Int
                ): Int = (boxStart + (boxEnd - boxStart) / 2) - (viewStart + (viewEnd - viewStart) / 2)
            }
            scroller.targetPosition = position
            lm.startSmoothScroll(scroller)
        } else {
            val halfHeight = (binding.rvLyricsLines.height / 2).coerceAtLeast(0)
            lm.scrollToPositionWithOffset(position, halfHeight)
        }
    }

    private fun showSourceInfoDialog() {
        val doc = currentDoc
        val details = buildString {
            append("Origen: ").append(doc.sourceType.displayLabel).append('\n')
            append("Etiqueta: ").append(doc.sourceLabel).append('\n')
            append("Sincronización: ").append(if (doc.isSynced) "Sí (LRC con marcas de tiempo)" else "No (texto plano)").append('\n')
            append("Líneas: ").append(doc.lines.size)
            doc.metadata.title?.let { append("\nTítulo LRC: ").append(it) }
            doc.metadata.artist?.let { append("\nArtista LRC: ").append(it) }
            doc.metadata.album?.let { append("\nÁlbum LRC: ").append(it) }
            doc.metadata.by?.let { append("\nAutor LRC: ").append(it) }
            if (doc.metadata.offsetMs != 0L) {
                append("\nOffset: ").append(doc.metadata.offsetMs).append(" ms")
            }
            doc.errorNote?.let { append("\nNota: ").append(it) }
        }
        val builder = GlassDialog.builder(requireContext())
            .setTitle(getString(R.string.lyrics_source_dialog_title))
            .setMessage(details)
            .setPositiveButton(getString(R.string.action_close), null)

        val track = viewModel.playbackState.value.currentTrack
        if (track != null && viewModel.prefs.value.manualLyricsUris.containsKey(track.contentUri)) {
            builder.setNeutralButton(getString(R.string.lyrics_action_remove_manual)) { _, _ ->
                viewModel.removeManualLyricsForTrack(track.contentUri)
            }
        }
        builder.show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "LYRICS"
        private const val STATE_EXPANDED_MODE = "lyrics_expanded_mode"
    }
}
