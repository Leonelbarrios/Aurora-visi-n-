package com.example.ui.lyrics

import android.graphics.Typeface
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.core.FormatUtils
import com.example.databinding.ItemLyricsLineBinding
import com.example.lyrics.LyricsLine
import com.example.ui.common.AuroraThemeColors

class LyricsAdapter(
    private val onLineClick: (LyricsLine) -> Unit
) : RecyclerView.Adapter<LyricsAdapter.LineVH>() {

    private var lines: List<LyricsLine> = emptyList()
    private var activeIndex: Int = -1
    private var isSynced: Boolean = false
    private var showTimestamps: Boolean = false
    private var textScale: Float = 1.0f

    fun submitLyrics(newLines: List<LyricsLine>, synced: Boolean) {
        lines = newLines
        isSynced = synced
        activeIndex = -1
        notifyDataSetChanged()
    }

    fun setActiveIndex(newIndex: Int) {
        if (newIndex == activeIndex) return
        val old = activeIndex
        activeIndex = newIndex
        if (old in lines.indices) notifyItemChanged(old, PAYLOAD_HIGHLIGHT)
        if (newIndex in lines.indices) notifyItemChanged(newIndex, PAYLOAD_HIGHLIGHT)
        // Update immediate neighbors subtly without full adapter churn
        if (old - 1 in lines.indices) notifyItemChanged(old - 1, PAYLOAD_HIGHLIGHT)
        if (old + 1 in lines.indices) notifyItemChanged(old + 1, PAYLOAD_HIGHLIGHT)
        if (newIndex - 1 in lines.indices) notifyItemChanged(newIndex - 1, PAYLOAD_HIGHLIGHT)
        if (newIndex + 1 in lines.indices) notifyItemChanged(newIndex + 1, PAYLOAD_HIGHLIGHT)
    }

    fun setTextScale(scale: Float) {
        val clamped = scale.coerceIn(0.85f, 1.45f)
        if (clamped == textScale) return
        textScale = clamped
        notifyDataSetChanged()
    }

    fun setShowTimestamps(show: Boolean) {
        if (show == showTimestamps) return
        showTimestamps = show
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LineVH {
        val binding = ItemLyricsLineBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return LineVH(binding)
    }

    override fun onBindViewHolder(holder: LineVH, position: Int) {
        holder.bind(lines[position], position)
    }

    override fun onBindViewHolder(holder: LineVH, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_HIGHLIGHT)) {
            holder.applyHighlightState(position)
        } else {
            holder.bind(lines[position], position)
        }
    }

    override fun getItemCount(): Int = lines.size

    inner class LineVH(private val binding: ItemLyricsLineBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(line: LyricsLine, position: Int) {
            val isBlankInstrumental = line.text.isBlank()
            binding.lyricsLineText.text = if (isBlankInstrumental) "♪" else line.text
            val timeMs = line.timeMs
            if (isSynced && showTimestamps && timeMs != null) {
                binding.lyricsLineTime.visibility = View.VISIBLE
                binding.lyricsLineTime.text = FormatUtils.formatDuration(timeMs)
            } else {
                binding.lyricsLineTime.visibility = View.GONE
            }
            binding.lyricsLineRoot.isClickable = isSynced && timeMs != null
            binding.lyricsLineRoot.isFocusable = isSynced && timeMs != null
            binding.lyricsLineRoot.setOnClickListener {
                if (isSynced && timeMs != null) {
                    onLineClick(line)
                }
            }
            applyHighlightState(position)
        }

        fun applyHighlightState(position: Int) {
            val ctx = binding.root.context
            val isActive = isSynced && position == activeIndex
            val isAdjacent = isSynced && activeIndex >= 0 && kotlin.math.abs(position - activeIndex) == 1
            val baseSizeSp = when {
                isActive -> 21f
                !isSynced -> 17f
                isAdjacent -> 17.5f
                else -> 16f
            }
            binding.lyricsLineText.setTextSize(TypedValue.COMPLEX_UNIT_SP, baseSizeSp * textScale)
            binding.lyricsLineText.typeface = if (isActive || !isSynced) {
                Typeface.DEFAULT_BOLD.takeIf { isActive } ?: Typeface.DEFAULT
            } else {
                Typeface.DEFAULT
            }
            val color = when {
                isActive -> AuroraThemeColors.resolve(ctx, R.attr.auroraColorTextPrimary, R.color.aurora_soft_white)
                !isSynced -> AuroraThemeColors.resolve(ctx, R.attr.auroraColorTextPrimary, R.color.aurora_soft_white)
                else -> AuroraThemeColors.resolve(ctx, R.attr.auroraColorTextSecondary, R.color.aurora_muted_silver)
            }
            binding.lyricsLineText.setTextColor(color)
            binding.lyricsLineText.alpha = when {
                isActive -> 1.0f
                !isSynced -> 0.92f
                isAdjacent -> 0.72f
                else -> 0.44f
            }
            binding.lyricsLineTime.setTextColor(
                if (isActive) {
                    AuroraThemeColors.resolve(ctx, R.attr.auroraColorAccent, R.color.aurora_ice_cyan)
                } else {
                    AuroraThemeColors.resolve(ctx, R.attr.auroraColorTextSecondary, R.color.aurora_muted_silver)
                }
            )
        }
    }

    companion object {
        private const val PAYLOAD_HIGHLIGHT = "highlight"
    }
}
