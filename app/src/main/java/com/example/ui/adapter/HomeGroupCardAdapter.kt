package com.example.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.databinding.ItemRecentCardBinding
import com.example.performance.ArtworkCache
import com.example.ui.common.ArtworkBinder
import com.example.ui.glass.AuroraGlassTier

class HomeGroupCardAdapter(
    private val artworkCache: ArtworkCache,
    private val onGroupClick: (LibraryGroupItem) -> Unit
) : ListAdapter<LibraryGroupItem, HomeGroupCardAdapter.Holder>(Diff) {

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

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding =
            ItemRecentCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position), bindArtwork = true)
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            holder.bind(getItem(position), bindArtwork = true)
            return
        }
        val needArtwork = payloads.any { it == PAYLOAD_ARTWORK }
        holder.bind(getItem(position), bindArtwork = needArtwork)
    }

    inner class Holder(
        private val binding: ItemRecentCardBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: LibraryGroupItem, bindArtwork: Boolean) {
            (binding.root as? com.example.ui.glass.GlassCard)?.glassTier = glassTier
            binding.cardTitle.text = item.title
            binding.cardSubtitle.text = item.subtitle

            if (bindArtwork) {
                if (item.videoUri != null && allowArtwork) {
                    binding.cardArtwork.setPadding(0, 0, 0, 0)
                    com.example.ui.video.VideoArtworkBinder.bind(
                        imageView = binding.cardArtwork,
                        videoUri = item.videoUri,
                        artworkCache = artworkCache,
                        allowArtwork = true,
                        targetWidthPx = 192,
                        targetHeightPx = 192,
                        fallbackRes = item.iconRes
                    )
                } else if (item.artworkUri != null && item.artworkTrackUri != null && allowArtwork) {
                    binding.cardArtwork.setPadding(0, 0, 0, 0)
                    ArtworkBinder.bind(
                        imageView = binding.cardArtwork,
                        trackUri = item.artworkTrackUri,
                        artworkUri = item.artworkUri,
                        artworkCache = artworkCache,
                        allowArtwork = true,
                        targetPx = 192,
                        fallbackRes = item.iconRes
                    )
                } else {
                    val pad = ArtworkBinder.dp(binding.root.context, 24)
                    binding.cardArtwork.setPadding(pad, pad, pad, pad)
                    binding.cardArtwork.scaleType = ImageView.ScaleType.CENTER_INSIDE
                    binding.cardArtwork.setImageResource(item.iconRes)
                }
            }

            binding.root.setOnClickListener { onGroupClick(item) }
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
