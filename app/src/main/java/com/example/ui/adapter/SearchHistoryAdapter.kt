package com.example.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.databinding.ItemSearchHistoryBinding

/**
 * Flat Level 2 adapter for local-only recent search queries (max 15 items).
 */
class SearchHistoryAdapter(
    private val onSelect: (String) -> Unit,
    private val onRemove: (String) -> Unit
) : ListAdapter<String, SearchHistoryAdapter.HistoryVH>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): HistoryVH {
        val binding = ItemSearchHistoryBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return HistoryVH(binding)
    }

    override fun onBindViewHolder(holder: HistoryVH, position: Int) {
        holder.bind(getItem(position))
    }

    inner class HistoryVH(
        private val binding: ItemSearchHistoryBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(query: String) {
            binding.historyQueryText.text = query
            binding.root.setOnClickListener { onSelect(query) }
            binding.btnHistoryRemove.setOnClickListener { onRemove(query) }
        }
    }

    private object Diff : DiffUtil.ItemCallback<String>() {
        override fun areItemsTheSame(oldItem: String, newItem: String): Boolean = oldItem == newItem
        override fun areContentsTheSame(oldItem: String, newItem: String): Boolean = oldItem == newItem
    }
}
