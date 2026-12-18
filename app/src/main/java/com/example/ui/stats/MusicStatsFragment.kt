package com.example.ui.stats

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.databinding.FragmentMusicStatsBinding
import com.example.presentation.MainViewModel
import com.example.stats.MusicStatsSummary
import com.example.stats.StatsPeriod
import com.example.ui.common.AuroraHostNavigator
import com.example.ui.common.AuroraPersonalizationRuntime
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.GlassChip
import com.example.ui.glass.GlassMotion
import kotlinx.coroutines.launch

/**
 * Offline Music Statistics hub backed strictly by real Room `track_stats` and `listening_events`.
 * Never fabricates historical listening durations or daily charts.
 */
class MusicStatsFragment : Fragment() {

    private var _binding: FragmentMusicStatsBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentMusicStatsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val navigator = activity as? AuroraHostNavigator

        binding.btnStatsBack.setOnClickListener { navigator?.navigateBack() }

        val marginEnd = GlassMotion.dp(requireContext(), 8)
        StatsPeriod.entries.forEach { period ->
            val chip = GlassChip(requireContext()).apply {
                setLabel(period.label)
                tag = period
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, marginEnd, 0) }
                setOnClickListener { viewModel.setStatsPeriod(period) }
            }
            binding.statsPeriodChips.addView(chip)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.engineSpec.collect { spec ->
                        val tier = AuroraGlassTier.fromEngineMode(spec.mode)
                        binding.btnStatsBack.glassTier = tier
                        for (i in 0 until binding.statsPeriodChips.childCount) {
                            (binding.statsPeriodChips.getChildAt(i) as? GlassChip)?.glassTier = tier
                        }
                        AuroraPersonalizationRuntime.applyBackdrop(
                            binding.statsRoot,
                            spec.mode,
                            viewModel.prefs.value.backdropStyle
                        )
                    }
                }

                launch {
                    viewModel.statsSummary.collect { summary ->
                        renderSummary(summary, navigator)
                    }
                }
            }
        }
    }

    private fun renderSummary(summary: MusicStatsSummary, navigator: AuroraHostNavigator?) {
        for (i in 0 until binding.statsPeriodChips.childCount) {
            val chip = binding.statsPeriodChips.getChildAt(i) as? GlassChip ?: continue
            chip.isSelected = chip.tag == summary.period
        }

        binding.statsKpiTime.text = if (summary.hasReliableListeningTime) {
            formatListeningDuration(summary.totalListeningMs)
        } else {
            "—"
        }
        binding.statsKpiStarted.text = summary.totalStartedPlays.toString()
        binding.statsKpiCompleted.text = summary.totalCompletedPlays.toString()
        binding.statsKpiPartial.text = summary.totalPartialPlays.toString()
        binding.statsKpiFavorites.text = summary.favoritesCount.toString()

        when {
            summary.hasLegacyCountsOnly -> {
                binding.statsHonestyNote.visibility = View.VISIBLE
                binding.statsHonestyNote.text = getString(R.string.stats_legacy_note)
            }
            !summary.hasReliableListeningTime && summary.period != StatsPeriod.ALL_TIME -> {
                binding.statsHonestyNote.visibility = View.VISIBLE
                binding.statsHonestyNote.text = getString(R.string.stats_period_empty_note, summary.period.label)
            }
            else -> binding.statsHonestyNote.visibility = View.GONE
        }

        if (summary.hasDailyHistory) {
            binding.statsDailyChart.visibility = View.VISIBLE
            binding.statsChartEmpty.visibility = View.GONE
            binding.statsDailyChart.submitPoints(summary.dailyActivity)
        } else {
            binding.statsDailyChart.visibility = View.GONE
            binding.statsChartEmpty.visibility = View.VISIBLE
        }

        binding.statsEmptyState.visibility = if (summary.hasAnyData) View.GONE else View.VISIBLE

        renderTrackList(
            header = binding.statsTracksHeader,
            container = binding.statsTopTracksContainer,
            items = summary.topTracks.map { item ->
                Triple(
                    item.track.title,
                    buildString {
                        append(item.track.artist)
                        append(" · ")
                        append(item.startedCount).append(" ini")
                        if (item.completedCount > 0) append(" · ").append(item.completedCount).append(" comp")
                    },
                    if (item.listenedMs > 0L) formatListeningDuration(item.listenedMs) else "${item.startedCount}×"
                ) to { viewModel.playTracks(listOf(item.track), 0) }
            }
        )

        renderTrackList(
            header = binding.statsArtistsHeader,
            container = binding.statsTopArtistsContainer,
            items = summary.topArtists.map { artist ->
                Triple(
                    artist.artistName,
                    "${artist.trackCount} pistas · ${artist.playCount} reproducciones",
                    if (artist.listenedMs > 0L) formatListeningDuration(artist.listenedMs) else "${artist.playCount}×"
                ) to { navigator?.openLibraryArtistGroup(artist.artistName) }
            }
        )

        renderTrackList(
            header = binding.statsAlbumsHeader,
            container = binding.statsTopAlbumsContainer,
            items = summary.topAlbums.map { album ->
                Triple(
                    album.albumName,
                    "${album.artistName} · ${album.playCount} reproducciones",
                    if (album.listenedMs > 0L) formatListeningDuration(album.listenedMs) else "${album.playCount}×"
                ) to { navigator?.openLibraryAlbumGroup(album.albumName, album.albumId) }
            }
        )

        renderTrackList(
            header = binding.statsRecentHeader,
            container = binding.statsRecentContainer,
            items = summary.recentTracks.map { item ->
                Triple(
                    item.track.title,
                    item.track.artist,
                    if (item.listenedMs > 0L) formatListeningDuration(item.listenedMs) else "${item.startedCount}×"
                ) to { viewModel.playTracks(listOf(item.track), 0) }
            }
        )
    }

    private fun renderTrackList(
        header: View,
        container: LinearLayout,
        items: List<Pair<Triple<String, String, String>, () -> Unit>>
    ) {
        container.removeAllViews()
        if (items.isEmpty()) {
            header.visibility = View.GONE
            container.visibility = View.GONE
            return
        }
        header.visibility = View.VISIBLE
        container.visibility = View.VISIBLE

        val ctx = requireContext()
        val padH = GlassMotion.dp(ctx, 14)
        val padV = GlassMotion.dp(ctx, 10)
        val gap = GlassMotion.dp(ctx, 6)
        val minH = GlassMotion.dp(ctx, 48)

        items.forEachIndexed { idx, (triple, onClick) ->
            val (title, subtitle, trailing) = triple
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                minimumHeight = minH
                setBackgroundResource(R.drawable.bg_row_flat_selector)
                setPadding(padH, padV, padH, padV)
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = gap }
                setOnClickListener { onClick() }
            }

            val rankTv = TextView(ctx).apply {
                text = "${idx + 1}"
                setTextAppearance(R.style.TextAppearance_Aurora_Timecode)
                layoutParams = LinearLayout.LayoutParams(GlassMotion.dp(ctx, 26), ViewGroup.LayoutParams.WRAP_CONTENT)
            }

            val textCol = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val titleTv = TextView(ctx).apply {
                text = title
                setTextAppearance(R.style.TextAppearance_Aurora_BodyStrong)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val subTv = TextView(ctx).apply {
                text = subtitle
                setTextAppearance(R.style.TextAppearance_Aurora_Caption)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            textCol.addView(titleTv)
            textCol.addView(subTv)

            val trailTv = TextView(ctx).apply {
                text = trailing
                setTextAppearance(R.style.TextAppearance_Aurora_Timecode)
                setPadding(GlassMotion.dp(ctx, 8), 0, 0, 0)
            }

            row.addView(rankTv)
            row.addView(textCol)
            row.addView(trailTv)
            container.addView(row)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "MUSIC_STATS"

        fun formatListeningDuration(ms: Long): String {
            val totalSec = (ms / 1_000L).coerceAtLeast(0L)
            val hours = totalSec / 3600L
            val mins = (totalSec % 3600L) / 60L
            val secs = totalSec % 60L
            return when {
                hours > 0L -> "${hours}h ${mins}m"
                mins > 0L -> "${mins}m ${secs}s"
                else -> "${secs}s"
            }
        }
    }
}
