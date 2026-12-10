package com.example.ui.adapter

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.core.FormatUtils
import com.example.databinding.ItemQueueTrackBinding
import com.example.domain.model.Track
import com.example.performance.ArtworkCache
import com.example.ui.common.AuroraThemeColors
import com.example.ui.common.ArtworkBinder
import com.example.ui.glass.AuroraGlassTier

class QueueAdapter(
    private val onSelectIndex: (Int) -> Unit,
    private val onMoveUp: ((Int) -> Unit)? = null,
    private val onMoveDown: ((Int) -> Unit)? = null,
    private val onRemove: ((Int) -> Unit)? = null,
    private val onStartDrag: ((RecyclerView.ViewHolder) -> Unit)? = null,
    private val artworkCache: ArtworkCache? = null
) : ListAdapter<Track, QueueAdapter.QueueViewHolder>(Diff) {

    var activeIndex: Int = -1
        set(value) {
            if (field != value) {
                val old = field
                field = value
                if (old in 0 until itemCount) notifyItemChanged(old, PAYLOAD_STATE)
                if (value in 0 until itemCount) notifyItemChanged(value, PAYLOAD_STATE)
            }
        }

    var currentTrackUri: String? = null
        set(value) {
            if (field != value) {
                val old = field
                field = value
                if (old != null) {
                    val idx = currentList.indexOfFirst { it.contentUri == old }
                    if (idx >= 0) notifyItemChanged(idx, PAYLOAD_STATE)
                }
                if (value != null) {
                    val idx = currentList.indexOfFirst { it.contentUri == value }
                    if (idx >= 0) notifyItemChanged(idx, PAYLOAD_STATE)
                }
            }
        }

    var allowArtwork: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                if (itemCount > 0) notifyItemRangeChanged(0, itemCount, PAYLOAD_ARTWORK)
            }
        }

    var glassTier: AuroraGlassTier = AuroraGlassTier.PREMIUM
        set(value) {
            if (field != value) {
                field = value
                if (itemCount > 0) notifyItemRangeChanged(0, itemCount, PAYLOAD_STATE)
            }
        }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): QueueViewHolder {
        val binding = ItemQueueTrackBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return QueueViewHolder(binding)
    }

    override fun onBindViewHolder(holder: QueueViewHolder, position: Int) {
        holder.bind(getItem(position), position, bindArtwork = true)
    }

    override fun onBindViewHolder(holder: QueueViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            holder.bind(getItem(position), position, bindArtwork = true)
            return
        }
        val needArtwork = payloads.any { it == PAYLOAD_ARTWORK }
        holder.bind(getItem(position), position, bindArtwork = needArtwork)
    }

    inner class QueueViewHolder(
        private val binding: ItemQueueTrackBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        @SuppressLint("ClickableViewAccessibility")
        fun bind(track: Track, position: Int, bindArtwork: Boolean) {
            val isCurrent = (activeIndex >= 0 && position == activeIndex) ||
                (currentTrackUri != null && track.contentUri == currentTrackUri)

            binding.root.glassTier = glassTier
            binding.root.isSelected = isCurrent

            binding.queueTitle.text = track.title
            binding.queueTitle.setTextColor(
                AuroraThemeColors.resolve(
                    binding.root.context,
                    if (isCurrent) R.attr.auroraColorAccent else R.attr.auroraColorTextPrimary,
                    if (isCurrent) R.color.aurora_ice_cyan else R.color.aurora_soft_white
                )
            )
            binding.queueSubtitle.text =
                "${track.artist} · ${FormatUtils.formatDuration(track.durationMs)}"

            if (bindArtwork) {
                if (artworkCache != null) {
                    ArtworkBinder.bind(
                        imageView = binding.queueArtwork,
                        trackUri = track.contentUri,
                        artworkUri = track.artworkUri,
                        artworkCache = artworkCache,
                        allowArtwork = allowArtwork,
                        targetPx = 112
                    )
                } else {
                    binding.queueArtwork.setImageResource(R.drawable.ic_music_note)
                }
            }

            binding.queueDragHandle.visibility = if (onStartDrag != null) View.VISIBLE else View.GONE
            binding.queueDragHandle.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    onStartDrag?.invoke(this)
                }
                false
            }

            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onSelectIndex(pos)
            }

            if (onRemove != null) {
                ViewCompat.addAccessibilityAction(
                    binding.root,
                    "Quitar de la cola"
                ) { _, _ ->
                    val pos = bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) {
                        onRemove.invoke(pos)
                        true
                    } else {
                        false
                    }
                }
            }
        }
    }

    private companion object {
        const val PAYLOAD_STATE = "state"
        const val PAYLOAD_ARTWORK = "artwork"
    }

    private object Diff : DiffUtil.ItemCallback<Track>() {
        override fun areItemsTheSame(oldItem: Track, newItem: Track): Boolean =
            oldItem.contentUri == newItem.contentUri

        override fun areContentsTheSame(oldItem: Track, newItem: Track): Boolean =
            oldItem == newItem
    }
}
