package com.example.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.core.FormatUtils
import com.example.databinding.ItemHomeVideoCardBinding
import com.example.domain.model.VideoItem
import com.example.performance.ArtworkCache
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.video.VideoArtworkBinder

class HomeVideoCardAdapter(
    private val artworkCache: ArtworkCache,
    private val onVideoClick: (VideoItem, Int) -> Unit
) : ListAdapter<VideoItem, HomeVideoCardAdapter.VideoCardVH>(Diff) {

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

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VideoCardVH {
        val binding = ItemHomeVideoCardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return VideoCardVH(binding)
    }

    override fun onBindViewHolder(holder: VideoCardVH, position: Int) {
        holder.bind(getItem(position), bindThumb = true)
    }

    override fun onBindViewHolder(holder: VideoCardVH, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            holder.bind(getItem(position), bindThumb = true)
            return
        }
        val needThumb = payloads.any { it == PAYLOAD_ARTWORK }
        holder.bind(getItem(position), bindThumb = needThumb)
    }

    inner class VideoCardVH(
        private val binding: ItemHomeVideoCardBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(video: VideoItem, bindThumb: Boolean) {
            (binding.root as? com.example.ui.glass.GlassCard)?.glassTier = glassTier
            val ctx = binding.root.context
            binding.homeVideoTitle.text = video.title
            binding.homeVideoSubtitle.text = if (video.hasMeaningfulResume) {
                ctx.getString(com.example.R.string.home_video_resume_at, FormatUtils.formatDuration(video.lastPositionMs))
            } else {
                video.folderName.ifBlank {
                    video.resolutionLabel.ifBlank { ctx.getString(com.example.R.string.home_video_local_label) }
                }
            }

            if (video.durationMs > 0L) {
                binding.homeVideoDuration.visibility = View.VISIBLE
                binding.homeVideoDuration.text = FormatUtils.formatDuration(video.durationMs)
            } else {
                binding.homeVideoDuration.visibility = View.GONE
            }

            if (video.hasMeaningfulResume && video.durationMs > 0L) {
                binding.homeVideoProgress.visibility = View.VISIBLE
                binding.homeVideoProgress.progress =
                    ((video.lastPositionMs * 1000L) / video.durationMs).toInt().coerceIn(0, 1000)
            } else {
                binding.homeVideoProgress.visibility = View.GONE
            }

            if (bindThumb) {
                VideoArtworkBinder.bind(
                    imageView = binding.homeVideoThumb,
                    videoUri = video.contentUri,
                    artworkCache = artworkCache,
                    allowArtwork = allowArtwork,
                    targetWidthPx = 224,
                    targetHeightPx = 126
                )
            }

            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    onVideoClick(video, pos)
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
