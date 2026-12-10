package com.example.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.databinding.ItemVideoCollectionBinding
import com.example.domain.model.VideoCollection
import com.example.performance.ArtworkCache
import com.example.ui.glass.AuroraGlassTier

class VideoCollectionAdapter(
    private val artworkCache: ArtworkCache,
    private val onOpen: (VideoCollection) -> Unit,
    private val onPlay: (VideoCollection) -> Unit,
    private val onShuffle: (VideoCollection) -> Unit,
    private val onRename: (VideoCollection) -> Unit,
    private val onDelete: (VideoCollection) -> Unit
) : ListAdapter<VideoCollection, VideoCollectionAdapter.CollectionViewHolder>(Diff) {

    var glassTier: AuroraGlassTier = AuroraGlassTier.PREMIUM
        set(value) {
            if (field != value) {
                field = value
                if (itemCount > 0) notifyItemRangeChanged(0, itemCount, PAYLOAD_STATE)
            }
        }

    var allowArtwork: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                if (itemCount > 0) notifyItemRangeChanged(0, itemCount, PAYLOAD_ARTWORK)
            }
        }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CollectionViewHolder {
        val binding = ItemVideoCollectionBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return CollectionViewHolder(binding)
    }

    override fun onBindViewHolder(holder: CollectionViewHolder, position: Int) {
        holder.bind(getItem(position), bindArtwork = true)
    }

    override fun onBindViewHolder(holder: CollectionViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            holder.bind(getItem(position), bindArtwork = true)
            return
        }
        val needArtwork = payloads.any { it == PAYLOAD_ARTWORK }
        holder.bind(getItem(position), bindArtwork = needArtwork)
    }

    inner class CollectionViewHolder(
        private val binding: ItemVideoCollectionBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(collection: VideoCollection, bindArtwork: Boolean) {
            binding.root.glassTier = glassTier
            binding.videoColName.text = collection.name
            val count = collection.videos.size
            binding.videoColCount.text = if (count == 1) "1 vídeo" else "$count vídeos"

            if (bindArtwork) {
                binding.videoColArtwork.bindVideoCollage(
                    videos = collection.videos,
                    artworkCache = artworkCache,
                    allowArtwork = allowArtwork
                )
            }

            binding.root.setOnClickListener { onOpen(collection) }
            binding.btnVideoColMore.setOnClickListener { anchor ->
                PopupMenu(anchor.context, anchor).apply {
                    menu.add(0, 1, 0, "Reproducir")
                    menu.add(0, 2, 1, "Reproducción aleatoria")
                    menu.add(0, 3, 2, "Editar contenido")
                    menu.add(0, 4, 3, "Renombrar")
                    menu.add(0, 5, 4, "Eliminar")
                    setOnMenuItemClickListener { item ->
                        when (item.itemId) {
                            1 -> { onPlay(collection); true }
                            2 -> { onShuffle(collection); true }
                            3 -> { onOpen(collection); true }
                            4 -> { onRename(collection); true }
                            5 -> { onDelete(collection); true }
                            else -> false
                        }
                    }
                    show()
                }
            }
        }
    }

    private companion object {
        const val PAYLOAD_STATE = "state"
        const val PAYLOAD_ARTWORK = "artwork"
    }

    private object Diff : DiffUtil.ItemCallback<VideoCollection>() {
        override fun areItemsTheSame(oldItem: VideoCollection, newItem: VideoCollection): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: VideoCollection, newItem: VideoCollection): Boolean =
            oldItem == newItem
    }
}
