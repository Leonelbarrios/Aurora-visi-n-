package com.example.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.core.FormatUtils
import com.example.databinding.ItemGroupRowBinding
import com.example.databinding.ItemSectionHeaderBinding
import com.example.databinding.ItemTrackBinding
import com.example.databinding.ItemVideoListBinding
import com.example.domain.model.Track
import com.example.domain.model.VideoCollection
import com.example.domain.model.VideoItem
import com.example.performance.ArtworkCache
import com.example.ui.common.AuroraThemeColors
import com.example.ui.common.ArtworkBinder
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.video.VideoArtworkBinder

sealed class SearchUiItem {
    abstract val stableId: String

    data class Header(
        override val stableId: String,
        val title: String
    ) : SearchUiItem()

    data class GroupItem(
        override val stableId: String,
        val group: LibraryGroupItem
    ) : SearchUiItem()

    data class TrackItem(
        override val stableId: String,
        val track: Track
    ) : SearchUiItem()

    data class VideoRowItem(
        override val stableId: String,
        val video: VideoItem
    ) : SearchUiItem()

    data class VideoCollectionRowItem(
        override val stableId: String,
        val collection: VideoCollection
    ) : SearchUiItem()
}

class SearchResultsAdapter(
    private val artworkCache: ArtworkCache,
    private val onGroupClick: (LibraryGroupItem) -> Unit,
    private val onGroupPlay: (LibraryGroupItem) -> Unit,
    private val onTrackClick: (Track) -> Unit,
    private val onToggleFavorite: (Track) -> Unit,
    private val onPlayNext: (Track) -> Unit,
    private val onAddToQueueEnd: (Track) -> Unit,
    private val onAddToPlaylist: (Track) -> Unit,
    private val onShowTrackInfo: (Track) -> Unit,
    private val onGoToAlbum: ((Track) -> Unit)? = null,
    private val onGoToArtist: ((Track) -> Unit)? = null,
    private val onVideoClick: (VideoItem) -> Unit = {},
    private val onVideoPlayFromStart: (VideoItem) -> Unit = {},
    private val onVideoToggleFavorite: (VideoItem) -> Unit = {},
    private val onVideoAddToCollection: (VideoItem) -> Unit = {},
    private val onVideoShowInfo: (VideoItem) -> Unit = {},
    private val onVideoShare: (VideoItem) -> Unit = {},
    private val onVideoDelete: (VideoItem) -> Unit = {},
    private val onVideoCollectionOpen: (VideoCollection) -> Unit = {},
    private val onVideoCollectionPlay: (VideoCollection) -> Unit = {}
) : ListAdapter<SearchUiItem, RecyclerView.ViewHolder>(Diff) {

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

    var currentTrackUri: String? = null
        set(value) {
            if (field != value) {
                val old = field
                field = value
                notifyTrackUriChanged(old)
                notifyTrackUriChanged(value)
            }
        }

    var favoriteUris: Set<String> = emptySet()

    private fun notifyTrackUriChanged(uri: String?) {
        if (uri == null || itemCount == 0) return
        currentList.forEachIndexed { idx, item ->
            if (item is SearchUiItem.TrackItem && item.track.contentUri == uri) {
                notifyItemChanged(idx, PAYLOAD_STATE)
            }
        }
    }

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is SearchUiItem.Header -> TYPE_HEADER
        is SearchUiItem.GroupItem -> TYPE_GROUP
        is SearchUiItem.TrackItem -> TYPE_TRACK
        is SearchUiItem.VideoRowItem -> TYPE_VIDEO
        is SearchUiItem.VideoCollectionRowItem -> TYPE_VIDEO_COLLECTION
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_HEADER -> HeaderVH(ItemSectionHeaderBinding.inflate(inflater, parent, false))
            TYPE_GROUP -> GroupVH(ItemGroupRowBinding.inflate(inflater, parent, false))
            TYPE_VIDEO -> VideoVH(ItemVideoListBinding.inflate(inflater, parent, false))
            TYPE_VIDEO_COLLECTION -> VideoCollectionVH(ItemGroupRowBinding.inflate(inflater, parent, false))
            else -> TrackVH(ItemTrackBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        bindInternal(holder, position, bindArtwork = true)
    }

    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.isEmpty()) {
            bindInternal(holder, position, bindArtwork = true)
            return
        }
        val needArtwork = payloads.any { it == PAYLOAD_ARTWORK }
        bindInternal(holder, position, bindArtwork = needArtwork)
    }

    private fun bindInternal(holder: RecyclerView.ViewHolder, position: Int, bindArtwork: Boolean) {
        when (val item = getItem(position)) {
            is SearchUiItem.Header -> (holder as HeaderVH).bind(item)
            is SearchUiItem.GroupItem -> (holder as GroupVH).bind(item.group, bindArtwork)
            is SearchUiItem.TrackItem -> (holder as TrackVH).bind(item.track, bindArtwork)
            is SearchUiItem.VideoRowItem -> (holder as VideoVH).bind(item.video, bindArtwork)
            is SearchUiItem.VideoCollectionRowItem -> (holder as VideoCollectionVH).bind(item.collection, bindArtwork)
        }
    }

    inner class HeaderVH(
        private val binding: ItemSectionHeaderBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: SearchUiItem.Header) {
            binding.sectionHeader.setTitle(item.title)
            binding.sectionHeader.setAction(null, null)
        }
    }

    inner class GroupVH(
        private val binding: ItemGroupRowBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(group: LibraryGroupItem, bindArtwork: Boolean) {
            binding.root.glassTier = glassTier
            binding.groupTitle.text = group.title
            binding.groupSubtitle.text = group.subtitle
            if (bindArtwork) {
                ArtworkBinder.bind(
                    imageView = binding.groupIcon,
                    trackUri = group.artworkTrackUri,
                    artworkUri = group.artworkUri,
                    artworkCache = artworkCache,
                    allowArtwork = allowArtwork && group.artworkTrackUri != null,
                    targetPx = 128,
                    fallbackRes = group.iconRes
                )
            }
            binding.root.setOnClickListener { onGroupClick(group) }
            binding.btnGroupPlay.setOnClickListener { onGroupPlay(group) }
        }
    }

    inner class VideoCollectionVH(
        private val binding: ItemGroupRowBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(col: VideoCollection, bindArtwork: Boolean) {
            binding.root.glassTier = glassTier
            binding.groupTitle.text = col.name
            val count = col.videos.size
            binding.groupSubtitle.text =
                if (count == 1) "Colección de vídeo · 1 vídeo" else "Colección de vídeo · $count vídeos"
            if (bindArtwork) {
                VideoArtworkBinder.bind(
                    imageView = binding.groupIcon,
                    videoUri = col.videos.firstOrNull()?.contentUri,
                    artworkCache = artworkCache,
                    allowArtwork = allowArtwork && col.videos.isNotEmpty(),
                    targetWidthPx = 128,
                    targetHeightPx = 128,
                    fallbackRes = R.drawable.ic_video
                )
            }
            binding.root.setOnClickListener { onVideoCollectionOpen(col) }
            binding.btnGroupPlay.setOnClickListener { onVideoCollectionPlay(col) }
        }
    }

    inner class TrackVH(
        private val binding: ItemTrackBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(track: Track, bindArtwork: Boolean) {
            val isCurrent = track.contentUri == currentTrackUri
            val ctx = binding.root.context

            binding.root.glassTier = glassTier
            binding.root.isSelected = isCurrent
            binding.trackSelectCheck.visibility = View.GONE
            binding.trackTitle.text = track.title
            binding.trackTitle.setTextColor(
                AuroraThemeColors.resolve(
                    ctx,
                    if (isCurrent) R.attr.auroraColorAccent else R.attr.auroraColorTextPrimary,
                    if (isCurrent) R.color.aurora_ice_cyan else R.color.aurora_soft_white
                )
            )
            val sourceTag = if (track.isSafSource) " · SAF" else ""
            binding.trackSubtitle.text = "${track.artist} · ${track.album}$sourceTag"
            if (track.durationMs > 0L) {
                binding.trackDuration.text = FormatUtils.formatDuration(track.durationMs)
                binding.trackDuration.visibility = View.VISIBLE
            } else {
                binding.trackDuration.visibility = View.GONE
            }

            if (bindArtwork) {
                ArtworkBinder.bind(
                    imageView = binding.trackArtwork,
                    trackUri = track.contentUri,
                    artworkUri = track.artworkUri,
                    artworkCache = artworkCache,
                    allowArtwork = allowArtwork,
                    targetPx = 128
                )
            }

            binding.btnMore.visibility = View.VISIBLE
            binding.root.setOnClickListener { onTrackClick(track) }
            binding.btnMore.setOnClickListener { anchor ->
                ArtworkBinder.showTrackPopupMenu(
                    anchor = anchor,
                    isFavorite = track.contentUri in favoriteUris,
                    onPlayNow = { onTrackClick(track) },
                    onPlayNext = { onPlayNext(track) },
                    onAddToQueueEnd = { onAddToQueueEnd(track) },
                    onAddToPlaylist = { onAddToPlaylist(track) },
                    onToggleFavorite = { onToggleFavorite(track) },
                    onGoToAlbum = onGoToAlbum?.let { cb -> { cb(track) } },
                    onGoToArtist = onGoToArtist?.let { cb -> { cb(track) } },
                    onShowInfo = { onShowTrackInfo(track) }
                )
            }
        }
    }

    inner class VideoVH(
        private val binding: ItemVideoListBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(video: VideoItem, bindThumb: Boolean) {
            binding.root.glassTier = glassTier
            binding.videoTitle.text = video.title
            val compactMeta = VideoArtworkBinder.formatCompactMeta(video)
            binding.videoSubtitle.text = if (video.hasMeaningfulResume) {
                "En ${FormatUtils.formatDuration(video.lastPositionMs)} · $compactMeta"
            } else {
                compactMeta
            }
            if (video.durationMs > 0L) {
                binding.videoDurationBadge.visibility = View.VISIBLE
                binding.videoDurationBadge.text = FormatUtils.formatDuration(video.durationMs)
            } else {
                binding.videoDurationBadge.visibility = View.GONE
            }
            binding.videoFavoriteBadge.visibility = if (video.isFavorite) View.VISIBLE else View.GONE
            if (video.hasMeaningfulResume && video.durationMs > 0L) {
                binding.videoResumeProgress.visibility = View.VISIBLE
                binding.videoResumeProgress.progress =
                    ((video.lastPositionMs * 1000L) / video.durationMs).toInt().coerceIn(0, 1000)
            } else {
                binding.videoResumeProgress.visibility = View.GONE
            }

            if (bindThumb) {
                VideoArtworkBinder.bind(
                    imageView = binding.videoThumbnail,
                    videoUri = video.contentUri,
                    artworkCache = artworkCache,
                    allowArtwork = allowArtwork,
                    targetWidthPx = 192,
                    targetHeightPx = 108
                )
            }

            binding.root.setOnClickListener { onVideoClick(video) }
            binding.btnVideoMore.setOnClickListener { anchor ->
                VideoArtworkBinder.showVideoPopupMenu(
                    anchor = anchor,
                    video = video,
                    onPlayFromStart = { onVideoPlayFromStart(video) },
                    onResume = { onVideoClick(video) },
                    onToggleFavorite = { onVideoToggleFavorite(video) },
                    onAddToCollection = { onVideoAddToCollection(video) },
                    onShowInfo = { onVideoShowInfo(video) },
                    onShare = { onVideoShare(video) },
                    onDelete = { onVideoDelete(video) }
                )
            }
        }
    }

    private object Diff : DiffUtil.ItemCallback<SearchUiItem>() {
        override fun areItemsTheSame(oldItem: SearchUiItem, newItem: SearchUiItem): Boolean =
            oldItem.stableId == newItem.stableId

        override fun areContentsTheSame(oldItem: SearchUiItem, newItem: SearchUiItem): Boolean =
            oldItem == newItem
    }

    private companion object {
        const val TYPE_HEADER = 0
        const val TYPE_GROUP = 1
        const val TYPE_TRACK = 2
        const val TYPE_VIDEO = 3
        const val TYPE_VIDEO_COLLECTION = 4
        const val PAYLOAD_STATE = "state"
        const val PAYLOAD_ARTWORK = "artwork"
    }
}
