package com.example.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.domain.model.Track
import com.example.performance.ArtworkCache
import com.example.ui.common.ArtworkBinder
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.GlassCard
import com.google.android.material.imageview.ShapeableImageView

data class LibraryGroupItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val iconRes: Int,
    val artworkTrackUri: String? = null,
    val artworkUri: String? = null,
    val videoUri: String? = null,
    val tracks: List<Track>
)

class GroupAdapter(
    private val artworkCache: ArtworkCache,
    private val onGroupClick: (LibraryGroupItem) -> Unit,
    private val onGroupPlay: (LibraryGroupItem) -> Unit
) : ListAdapter<LibraryGroupItem, GroupAdapter.GroupViewHolder>(Diff) {

    var isGridMode: Boolean = false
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

    override fun getItemViewType(position: Int): Int =
        if (isGridMode) VIEW_TYPE_GRID else VIEW_TYPE_ROW

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): GroupViewHolder {
        val layoutRes = if (viewType == VIEW_TYPE_GRID) {
            R.layout.item_group_grid
        } else {
            R.layout.item_group_row
        }
        val view = LayoutInflater.from(parent.context).inflate(layoutRes, parent, false)
        return GroupViewHolder(view, isGrid = viewType == VIEW_TYPE_GRID)
    }

    override fun onBindViewHolder(holder: GroupViewHolder, position: Int) {
        holder.bind(getItem(position), bindArtwork = true)
    }

    override fun onBindViewHolder(holder: GroupViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            holder.bind(getItem(position), bindArtwork = true)
            return
        }
        val needArtwork = payloads.any { it == PAYLOAD_ARTWORK }
        holder.bind(getItem(position), bindArtwork = needArtwork)
    }

    inner class GroupViewHolder(
        itemView: View,
        private val isGrid: Boolean
    ) : RecyclerView.ViewHolder(itemView) {

        private val rootCard: GlassCard? = itemView as? GlassCard
        private val groupIcon: ShapeableImageView = itemView.findViewById(R.id.group_icon)
        private val groupTitle: TextView = itemView.findViewById(R.id.group_title)
        private val groupSubtitle: TextView = itemView.findViewById(R.id.group_subtitle)
        private val btnGroupPlay: ImageButton = itemView.findViewById(R.id.btn_group_play)

        fun bind(item: LibraryGroupItem, bindArtwork: Boolean) {
            rootCard?.glassTier = glassTier
            groupTitle.text = item.title
            groupSubtitle.text = item.subtitle

            val targetPx = if (isGrid) 224 else 128
            val fallbackPadDp = if (isGrid) 24 else 10

            if (bindArtwork) {
                if (item.videoUri != null && allowArtwork) {
                    groupIcon.setPadding(0, 0, 0, 0)
                    com.example.ui.video.VideoArtworkBinder.bind(
                        imageView = groupIcon,
                        videoUri = item.videoUri,
                        artworkCache = artworkCache,
                        allowArtwork = true,
                        targetWidthPx = targetPx,
                        targetHeightPx = targetPx,
                        fallbackRes = item.iconRes
                    )
                } else if (item.artworkUri != null && item.artworkTrackUri != null && allowArtwork) {
                    groupIcon.setPadding(0, 0, 0, 0)
                    ArtworkBinder.bind(
                        imageView = groupIcon,
                        trackUri = item.artworkTrackUri,
                        artworkUri = item.artworkUri,
                        artworkCache = artworkCache,
                        allowArtwork = true,
                        targetPx = targetPx,
                        fallbackRes = item.iconRes
                    )
                } else {
                    val pad = ArtworkBinder.dp(itemView.context, fallbackPadDp)
                    groupIcon.setPadding(pad, pad, pad, pad)
                    groupIcon.scaleType = ImageView.ScaleType.CENTER_INSIDE
                    groupIcon.setImageResource(item.iconRes)
                }
            }

            itemView.setOnClickListener { onGroupClick(item) }
            btnGroupPlay.setOnClickListener { onGroupPlay(item) }
        }
    }

    companion object {
        const val VIEW_TYPE_ROW = 0
        const val VIEW_TYPE_GRID = 1
        private const val PAYLOAD_STATE = "state"
        private const val PAYLOAD_ARTWORK = "artwork"
    }

    private object Diff : DiffUtil.ItemCallback<LibraryGroupItem>() {
        override fun areItemsTheSame(oldItem: LibraryGroupItem, newItem: LibraryGroupItem): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: LibraryGroupItem, newItem: LibraryGroupItem): Boolean =
            oldItem == newItem
    }
}
