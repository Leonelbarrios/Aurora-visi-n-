package com.example.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.databinding.ItemRecentCardBinding
import com.example.domain.model.Track
import com.example.performance.ArtworkCache
import com.example.ui.common.ArtworkBinder
import com.example.ui.glass.AuroraGlassTier

class RecentCardAdapter(
    private val artworkCache: ArtworkCache,
    private val onTrackClick: (Track, Int) -> Unit
) : ListAdapter<Track, RecentCardAdapter.RecentViewHolder>(Diff) {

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

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecentViewHolder {
        val binding =
            ItemRecentCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return RecentViewHolder(binding)
    }

    override fun onBindViewHolder(holder: RecentViewHolder, position: Int) {
        holder.bind(getItem(position), bindArtwork = true)
    }

    override fun onBindViewHolder(holder: RecentViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            holder.bind(getItem(position), bindArtwork = true)
            return
        }
        val needArtwork = payloads.any { it == PAYLOAD_ARTWORK }
        holder.bind(getItem(position), bindArtwork = needArtwork)
    }

    inner class RecentViewHolder(
        private val binding: ItemRecentCardBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(track: Track, bindArtwork: Boolean) {
            (binding.root as? com.example.ui.glass.GlassCard)?.glassTier = glassTier
            binding.cardTitle.text = track.title
            binding.cardSubtitle.text = track.artist
            if (bindArtwork) {
                ArtworkBinder.bind(
                    imageView = binding.cardArtwork,
                    trackUri = track.contentUri,
                    artworkUri = track.artworkUri,
                    artworkCache = artworkCache,
                    allowArtwork = allowArtwork,
                    targetPx = 192
                )
            }
            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    onTrackClick(track, pos)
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
