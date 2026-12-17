package com.example.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.core.FormatUtils
import com.example.databinding.ItemVideoGridBinding
import com.example.databinding.ItemVideoListBinding
import com.example.domain.model.VideoItem
import com.example.performance.ArtworkCache
import com.example.ui.glass.AuroraGlassCard
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.video.VideoArtworkBinder
import com.google.android.material.imageview.ShapeableImageView

class VideoAdapter(
    private val artworkCache: ArtworkCache,
    private val onVideoClick: (VideoItem) -> Unit,
    private val onPlayFromStart: (VideoItem) -> Unit,
    private val onResume: (VideoItem) -> Unit,
    private val onToggleFavorite: (VideoItem) -> Unit,
    private val onAddToCollection: (VideoItem) -> Unit,
    private val onShowInfo: (VideoItem) -> Unit,
    private val onShare: (VideoItem) -> Unit,
    private val onOpenFolder: ((VideoItem) -> Unit)? = null,
    private val onForgetProgress: ((VideoItem) -> Unit)? = null,
    private val onDelete: (VideoItem) -> Unit
) : ListAdapter<VideoItem, VideoAdapter.VideoViewHolder>(VideoDiff) {

    var isGridMode: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                if (itemCount > 0) notifyItemRangeChanged(0, itemCount)
            }
        }

    var allowArtwork: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                if (itemCount > 0) notifyItemRangeChanged(0, itemCount, PAYLOAD_THUMB)
            }
        }

    var glassTier: AuroraGlassTier = AuroraGlassTier.PREMIUM
        set(value) {
            if (field != value) {
                field = value
                if (itemCount > 0) notifyItemRangeChanged(0, itemCount, PAYLOAD_STATE)
            }
        }

    override fun getItemViewType(position: Int): Int =
        if (isGridMode) VIEW_TYPE_GRID else VIEW_TYPE_LIST

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VideoViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_TYPE_GRID) {
            val b = ItemVideoGridBinding.inflate(inflater, parent, false)
            VideoViewHolder(
                card = b.root,
                thumbnail = b.videoThumbnail,
                favoriteBadge = b.videoFavoriteBadge,
                durationBadge = b.videoDurationBadge,
                resumeProgress = b.videoResumeProgress,
                titleView = b.videoTitle,
                subtitleView = b.videoSubtitle,
                moreButton = b.btnVideoMore,
                thumbW = 240,
                thumbH = 135
            )
        } else {
            val b = ItemVideoListBinding.inflate(inflater, parent, false)
            VideoViewHolder(
                card = b.root,
                thumbnail = b.videoThumbnail,
                favoriteBadge = b.videoFavoriteBadge,
                durationBadge = b.videoDurationBadge,
                resumeProgress = b.videoResumeProgress,
                titleView = b.videoTitle,
                subtitleView = b.videoSubtitle,
                moreButton = b.btnVideoMore,
                thumbW = 192,
                thumbH = 108
            )
        }
    }

    override fun onBindViewHolder(holder: VideoViewHolder, position: Int) {
        holder.bind(getItem(position), bindThumb = true)
    }

    override fun onBindViewHolder(holder: VideoViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            holder.bind(getItem(position), bindThumb = true)
            return
        }
        val needThumb = payloads.any { it == PAYLOAD_THUMB }
        holder.bind(getItem(position), bindThumb = needThumb)
    }

    inner class VideoViewHolder(
        private val card: View,
        private val thumbnail: ShapeableImageView,
        private val favoriteBadge: ImageView,
        private val durationBadge: TextView,
        private val resumeProgress: ProgressBar,
        private val titleView: TextView,
        private val subtitleView: TextView,
        private val moreButton: ImageButton,
        private val thumbW: Int,
        private val thumbH: Int
    ) : RecyclerView.ViewHolder(card) {

        fun bind(video: VideoItem, bindThumb: Boolean) {
            (card as? AuroraGlassCard)?.glassTier = glassTier
            titleView.text = video.title
            val compactMeta = VideoArtworkBinder.formatCompactMeta(video)
            subtitleView.text = if (video.hasMeaningfulResume) {
                "En ${FormatUtils.formatDuration(video.lastPositionMs)} · $compactMeta"
            } else {
                compactMeta
            }

            if (video.durationMs > 0L) {
                durationBadge.visibility = View.VISIBLE
                durationBadge.text = FormatUtils.formatDuration(video.durationMs)
            } else {
                durationBadge.visibility = View.GONE
            }

            favoriteBadge.visibility = if (video.isFavorite) View.VISIBLE else View.GONE

            if (video.hasMeaningfulResume && video.durationMs > 0L) {
                resumeProgress.visibility = View.VISIBLE
                resumeProgress.progress = ((video.lastPositionMs * 1000L) / video.durationMs)
                    .toInt().coerceIn(0, 1000)
            } else {
                resumeProgress.visibility = View.GONE
            }

            if (bindThumb) {
                VideoArtworkBinder.bind(
                    imageView = thumbnail,
                    videoUri = video.contentUri,
                    artworkCache = artworkCache,
                    allowArtwork = allowArtwork,
                    targetWidthPx = thumbW,
                    targetHeightPx = thumbH
                )
            }

            card.setOnClickListener {
                if (bindingAdapterPosition != RecyclerView.NO_POSITION) {
                    onVideoClick(video)
                }
            }

            moreButton.setOnClickListener { anchor ->
                VideoArtworkBinder.showVideoPopupMenu(
                    anchor = anchor,
                    video = video,
                    onPlayFromStart = { onPlayFromStart(video) },
                    onResume = { onResume(video) },
                    onToggleFavorite = { onToggleFavorite(video) },
                    onAddToCollection = { onAddToCollection(video) },
                    onShowInfo = { onShowInfo(video) },
                    onShare = { onShare(video) },
                    onOpenFolder = onOpenFolder?.let { cb -> { cb(video) } },
                    onForgetProgress = onForgetProgress?.let { cb -> { cb(video) } },
                    onDelete = { onDelete(video) }
                )
            }
        }
    }

    companion object {
        const val VIEW_TYPE_GRID = 1
        const val VIEW_TYPE_LIST = 2
        private const val PAYLOAD_STATE = "state"
        private const val PAYLOAD_THUMB = "thumb"
    }

    private object VideoDiff : DiffUtil.ItemCallback<VideoItem>() {
        override fun areItemsTheSame(oldItem: VideoItem, newItem: VideoItem): Boolean =
            oldItem.contentUri == newItem.contentUri

        override fun areContentsTheSame(oldItem: VideoItem, newItem: VideoItem): Boolean =
            oldItem == newItem
    }
}
