package com.example.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.core.FormatUtils
import com.example.databinding.ItemVideoFolderBinding
import com.example.domain.model.VideoFolderGroup
import com.example.ui.glass.AuroraGlassTier

class VideoFolderAdapter(
    private val onFolderClick: (VideoFolderGroup) -> Unit,
    private val onRemoveSafFolder: (VideoFolderGroup) -> Unit
) : ListAdapter<VideoFolderGroup, VideoFolderAdapter.FolderViewHolder>(Diff) {

    var glassTier: AuroraGlassTier = AuroraGlassTier.PREMIUM
        set(value) {
            if (field != value) {
                field = value
                if (itemCount > 0) notifyItemRangeChanged(0, itemCount)
            }
        }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FolderViewHolder {
        val binding = ItemVideoFolderBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return FolderViewHolder(binding)
    }

    override fun onBindViewHolder(holder: FolderViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class FolderViewHolder(
        private val binding: ItemVideoFolderBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(folder: VideoFolderGroup) {
            binding.root.glassTier = glassTier
            binding.videoFolderName.text = folder.name

            val countLabel = if (folder.videos.size == 1) "1 vídeo" else "${folder.videos.size} vídeos"
            val totalBytes = folder.videos.sumOf { it.sizeBytes.coerceAtLeast(0L) }
            val parts = buildList {
                if (folder.isSafTree) add("SAF")
                add(countLabel)
                if (totalBytes > 0L) add(FormatUtils.formatFileSize(totalBytes))
            }
            binding.videoFolderMeta.text = parts.joinToString(" · ")

            binding.btnVideoFolderRemoveSaf.visibility = if (folder.isSafTree) View.VISIBLE else View.GONE
            binding.btnVideoFolderRemoveSaf.setOnClickListener { onRemoveSafFolder(folder) }
            binding.root.setOnClickListener { onFolderClick(folder) }
        }
    }

    private object Diff : DiffUtil.ItemCallback<VideoFolderGroup>() {
        override fun areItemsTheSame(oldItem: VideoFolderGroup, newItem: VideoFolderGroup): Boolean =
            oldItem.path == newItem.path

        override fun areContentsTheSame(oldItem: VideoFolderGroup, newItem: VideoFolderGroup): Boolean =
            oldItem == newItem
    }
}
