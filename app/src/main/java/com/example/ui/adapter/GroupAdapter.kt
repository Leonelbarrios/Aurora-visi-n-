package com.example.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemGroupRowBinding
import com.example.domain.model.Track
import com.example.performance.ArtworkCache
import com.example.ui.common.ArtworkBinder
import com.example.ui.glass.AuroraGlassTier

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

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): GroupViewHolder {
        val binding = ItemGroupRowBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return GroupViewHolder(binding)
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
        private val binding: ItemGroupRowBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: LibraryGroupItem, bindArtwork: Boolean) {
            binding.root.glassTier = glassTier
            binding.groupTitle.text = item.title
            binding.groupSubtitle.text = item.subtitle

            if (bindArtwork) {
                if (item.videoUri != null && allowArtwork) {
                    binding.groupIcon.setPadding(0, 0, 0, 0)
                    com.example.ui.video.VideoArtworkBinder.bind(
                        imageView = binding.groupIcon,
                        videoUri = item.videoUri,
                        artworkCache = artworkCache,
                        allowArtwork = true,
                        targetWidthPx = 128,
                        targetHeightPx = 128,
                        fallbackRes = item.iconRes
                    )
                } else if (item.artworkUri != null && item.artworkTrackUri != null && allowArtwork) {
                    binding.groupIcon.setPadding(0, 0, 0, 0)
                    ArtworkBinder.bind(
                        imageView = binding.groupIcon,
                        trackUri = item.artworkTrackUri,
                        artworkUri = item.artworkUri,
                        artworkCache = artworkCache,
                        allowArtwork = true,
                        targetPx = 128,
                        fallbackRes = item.iconRes
                    )
                } else {
                    val pad = ArtworkBinder.dp(binding.root.context, 10)
                    binding.groupIcon.setPadding(pad, pad, pad, pad)
                    binding.groupIcon.scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
                    binding.groupIcon.setImageResource(item.iconRes)
                }
            }

            binding.root.setOnClickListener { onGroupClick(item) }
            binding.btnGroupPlay.setOnClickListener { onGroupPlay(item) }
        }
    }

    private companion object {
        const val PAYLOAD_STATE = "state"
        const val PAYLOAD_ARTWORK = "artwork"
    }

    private object Diff : DiffUtil.ItemCallback<LibraryGroupItem>() {
        override fun areItemsTheSame(oldItem: LibraryGroupItem, newItem: LibraryGroupItem): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: LibraryGroupItem, newItem: LibraryGroupItem): Boolean =
            oldItem == newItem
    }
}
