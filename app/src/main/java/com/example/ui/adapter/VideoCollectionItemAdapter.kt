package com.example.ui.adapter

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.core.FormatUtils
import com.example.databinding.ItemVideoCollectionRowBinding
import com.example.domain.model.VideoItem
import com.example.performance.ArtworkCache
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.video.VideoArtworkBinder

class VideoCollectionItemAdapter(
    private val artworkCache: ArtworkCache,
    private val onSelectIndex: (Int) -> Unit,
    private val onRemove: (Int) -> Unit,
    private val onStartDrag: (RecyclerView.ViewHolder) -> Unit
) : ListAdapter<VideoItem, VideoCollectionItemAdapter.ItemViewHolder>(Diff) {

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

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ItemViewHolder {
        val binding = ItemVideoCollectionRowBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ItemViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ItemViewHolder, position: Int) {
        holder.bind(getItem(position), bindThumb = true)
    }

    override fun onBindViewHolder(holder: ItemViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            holder.bind(getItem(position), bindThumb = true)
            return
        }
        val needThumb = payloads.any { it == PAYLOAD_ARTWORK }
        holder.bind(getItem(position), bindThumb = needThumb)
    }

    inner class ItemViewHolder(
        private val binding: ItemVideoCollectionRowBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        @SuppressLint("ClickableViewAccessibility")
        fun bind(video: VideoItem, bindThumb: Boolean) {
            binding.root.glassTier = glassTier
            binding.videoColRowTitle.text = video.title

            val duration = if (video.durationMs > 0L) FormatUtils.formatDuration(video.durationMs) else "Local"
            val res = video.resolutionLabel
            val resume = if (video.hasMeaningfulResume) {
                "En ${FormatUtils.formatDuration(video.lastPositionMs)}"
            } else ""
            binding.videoColRowSubtitle.text = listOf(duration, res, resume)
                .filter { it.isNotBlank() }
                .joinToString(" · ")

            if (bindThumb) {
                VideoArtworkBinder.bind(
                    imageView = binding.videoColRowThumb,
                    videoUri = video.contentUri,
                    artworkCache = artworkCache,
                    allowArtwork = allowArtwork,
                    targetWidthPx = 168,
                    targetHeightPx = 96
                )
            }

            binding.videoColRowDrag.visibility = View.VISIBLE
            binding.videoColRowDrag.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    onStartDrag(this)
                }
                false
            }

            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onSelectIndex(pos)
            }

            ViewCompat.addAccessibilityAction(binding.root, "Quitar de la colección") { _, _ ->
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    onRemove(pos)
                    true
                } else {
                    false
                }
            }
        }
    }

    private companion object {
        const val PAYLOAD_STATE = "state"
        const val PAYLOAD_ARTWORK = "artwork"
    }

    private object Diff : DiffUtil.ItemCallback<VideoItem>() {
        override fun areItemsTheSame(oldItem: VideoItem, newItem: VideoItem): Boolean =
            oldItem.contentUri == newItem.contentUri

        override fun areContentsTheSame(oldItem: VideoItem, newItem: VideoItem): Boolean =
            oldItem == newItem
    }
}
