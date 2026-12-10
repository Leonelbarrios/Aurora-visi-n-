package com.example.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.databinding.ItemPlaylistBinding
import com.example.databinding.ItemPlaylistPickerBinding
import com.example.domain.model.Playlist
import com.example.performance.ArtworkCache
import com.example.ui.glass.AuroraGlassTier

class PlaylistAdapter(
    private val artworkCache: ArtworkCache,
    private val onOpen: (Playlist) -> Unit,
    private val onPlay: (Playlist) -> Unit,
    private val onShuffle: (Playlist) -> Unit,
    private val onAddToQueue: (Playlist) -> Unit,
    private val onRename: (Playlist) -> Unit,
    private val onDelete: (Playlist) -> Unit
) : ListAdapter<Playlist, PlaylistAdapter.PlaylistViewHolder>(Diff) {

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

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PlaylistViewHolder {
        val binding = ItemPlaylistBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return PlaylistViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PlaylistViewHolder, position: Int) {
        holder.bind(getItem(position), bindArtwork = true)
    }

    override fun onBindViewHolder(holder: PlaylistViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            holder.bind(getItem(position), bindArtwork = true)
            return
        }
        val needArtwork = payloads.any { it == PAYLOAD_ARTWORK }
        holder.bind(getItem(position), bindArtwork = needArtwork)
    }

    inner class PlaylistViewHolder(
        private val binding: ItemPlaylistBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(playlist: Playlist, bindArtwork: Boolean) {
            binding.root.glassTier = glassTier
            binding.playlistName.text = playlist.name
            val count = playlist.tracks.size
            binding.playlistCount.text = if (count == 1) "1 canción" else "$count canciones"

            if (bindArtwork) {
                binding.playlistArtwork.bindPlaylistCollage(
                    tracks = playlist.tracks,
                    artworkCache = artworkCache,
                    allowArtwork = allowArtwork
                )
            }

            binding.root.setOnClickListener { onOpen(playlist) }
            binding.btnPlaylistMore.setOnClickListener { anchor ->
                PopupMenu(anchor.context, anchor).apply {
                    menu.add(0, 1, 0, "Reproducir")
                    menu.add(0, 2, 1, "Mezclar")
                    menu.add(0, 3, 2, "Agregar a cola")
                    menu.add(0, 4, 3, "Editar contenido")
                    menu.add(0, 5, 4, "Renombrar")
                    menu.add(0, 6, 5, "Eliminar")
                    setOnMenuItemClickListener { item ->
                        when (item.itemId) {
                            1 -> { onPlay(playlist); true }
                            2 -> { onShuffle(playlist); true }
                            3 -> { onAddToQueue(playlist); true }
                            4 -> { onOpen(playlist); true }
                            5 -> { onRename(playlist); true }
                            6 -> { onDelete(playlist); true }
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

    private object Diff : DiffUtil.ItemCallback<Playlist>() {
        override fun areItemsTheSame(oldItem: Playlist, newItem: Playlist): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: Playlist, newItem: Playlist): Boolean =
            oldItem == newItem
    }
}

class PlaylistPickerAdapter(
    private val playlists: List<Playlist>,
    private val onSelect: (Playlist) -> Unit
) : RecyclerView.Adapter<PlaylistPickerAdapter.PickerViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PickerViewHolder {
        val binding = ItemPlaylistPickerBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return PickerViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PickerViewHolder, position: Int) {
        val pl = playlists[position]
        holder.binding.pickerPlaylistName.text = pl.name
        holder.binding.pickerPlaylistCount.text =
            if (pl.tracks.size == 1) "1 canción" else "${pl.tracks.size} canciones"
        holder.binding.root.setOnClickListener { onSelect(pl) }
    }

    override fun getItemCount(): Int = playlists.size

    class PickerViewHolder(val binding: ItemPlaylistPickerBinding) : RecyclerView.ViewHolder(binding.root)
}
