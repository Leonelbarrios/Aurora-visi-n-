package com.example.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.core.FormatUtils
import com.example.databinding.ItemTrackBinding
import com.example.domain.model.Track
import com.example.performance.ArtworkCache
import com.example.ui.common.AuroraThemeColors
import com.example.ui.common.ArtworkBinder
import com.example.ui.glass.AuroraGlassTier

class TrackAdapter(
    private val artworkCache: ArtworkCache,
    private val onTrackClick: (Track, Int) -> Unit,
    private val onToggleFavorite: (Track) -> Unit,
    private val onPlayNext: (Track) -> Unit,
    private val onAddToPlaylist: (Track) -> Unit,
    private val onAddToQueueEnd: ((Track) -> Unit)? = null,
    private val onGoToAlbum: ((Track) -> Unit)? = null,
    private val onGoToArtist: ((Track) -> Unit)? = null,
    private val onShowTrackInfo: ((Track) -> Unit)? = null,
    private val onToggleSelect: ((Track) -> Unit)? = null
) : ListAdapter<Track, TrackAdapter.TrackViewHolder>(TrackDiffCallback) {

    var currentTrackUri: String? = null
        set(value) {
            if (field != value) {
                val old = field
                field = value
                notifyUriChanged(old, PAYLOAD_STATE)
                notifyUriChanged(value, PAYLOAD_STATE)
            }
        }

    var favoriteUris: Set<String> = emptySet()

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

    var selectionMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (itemCount > 0) notifyItemRangeChanged(0, itemCount, PAYLOAD_STATE)
            }
        }

    var selectedUris: Set<String> = emptySet()
        set(value) {
            if (field != value) {
                val old = field
                field = value
                if (itemCount > 0) {
                    val diffCount = old.size + value.size - 2 * old.intersect(value).size
                    if (diffCount in 1..12) {
                        currentList.forEachIndexed { idx, track ->
                            val was = track.contentUri in old
                            val now = track.contentUri in value
                            if (was != now) notifyItemChanged(idx, PAYLOAD_STATE)
                        }
                    } else {
                        notifyItemRangeChanged(0, itemCount, PAYLOAD_STATE)
                    }
                }
            }
        }

    private fun notifyUriChanged(uri: String?, payload: Any) {
        if (uri == null || itemCount == 0) return
        val idx = currentList.indexOfFirst { it.contentUri == uri }
        if (idx >= 0) notifyItemChanged(idx, payload)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TrackViewHolder {
        val binding = ItemTrackBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return TrackViewHolder(binding)
    }

    override fun onBindViewHolder(holder: TrackViewHolder, position: Int) {
        holder.bind(getItem(position), bindArtwork = true)
    }

    override fun onBindViewHolder(holder: TrackViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            holder.bind(getItem(position), bindArtwork = true)
            return
        }
        val needArtwork = payloads.any { it == PAYLOAD_ARTWORK }
        holder.bind(getItem(position), bindArtwork = needArtwork)
    }

    inner class TrackViewHolder(
        private val binding: ItemTrackBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(track: Track, bindArtwork: Boolean) {
            val isCurrent = track.contentUri == currentTrackUri
            val isChecked = track.contentUri in selectedUris
            val ctx = binding.root.context

            binding.root.glassTier = glassTier
            binding.root.isSelected = if (selectionMode) isChecked else isCurrent

            binding.trackSelectCheck.visibility = if (selectionMode) View.VISIBLE else View.GONE
            binding.trackSelectCheck.setImageResource(R.drawable.ic_check)
            binding.trackSelectCheck.setColorFilter(
                AuroraThemeColors.resolve(
                    ctx,
                    if (isChecked) R.attr.auroraColorAccent else R.attr.auroraColorTextSecondary,
                    if (isChecked) R.color.aurora_ice_cyan else R.color.aurora_muted_silver
                )
            )
            binding.trackSelectCheck.alpha = if (isChecked) 1f else 0.35f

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
                binding.trackDuration.visibility = if (selectionMode) View.GONE else View.VISIBLE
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

            binding.btnMore.visibility = if (selectionMode) View.GONE else View.VISIBLE

            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                if (selectionMode) {
                    onToggleSelect?.invoke(track)
                } else {
                    onTrackClick(track, pos)
                }
            }
            binding.root.setOnLongClickListener {
                if (onToggleSelect != null) {
                    onToggleSelect.invoke(track)
                    true
                } else {
                    false
                }
            }
            binding.btnMore.setOnClickListener { anchor ->
                val pos = bindingAdapterPosition.coerceAtLeast(0)
                ArtworkBinder.showTrackPopupMenu(
                    anchor = anchor,
                    isFavorite = track.contentUri in favoriteUris,
                    onPlayNow = { onTrackClick(track, pos) },
                    onPlayNext = { onPlayNext(track) },
                    onAddToQueueEnd = onAddToQueueEnd?.let { cb -> { cb(track) } },
                    onAddToPlaylist = { onAddToPlaylist(track) },
                    onToggleFavorite = { onToggleFavorite(track) },
                    onGoToAlbum = onGoToAlbum?.let { cb -> { cb(track) } },
                    onGoToArtist = onGoToArtist?.let { cb -> { cb(track) } },
                    onShowInfo = onShowTrackInfo?.let { cb -> { cb(track) } }
                )
            }
        }
    }

    private companion object {
        const val PAYLOAD_STATE = "state"
        const val PAYLOAD_ARTWORK = "artwork"
    }

    private object TrackDiffCallback : DiffUtil.ItemCallback<Track>() {
        override fun areItemsTheSame(oldItem: Track, newItem: Track): Boolean =
            oldItem.contentUri == newItem.contentUri

        override fun areContentsTheSame(oldItem: Track, newItem: Track): Boolean =
            oldItem == newItem
    }
}
