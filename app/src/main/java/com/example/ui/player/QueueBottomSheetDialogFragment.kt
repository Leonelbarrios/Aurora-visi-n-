package com.example.ui.player

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.BottomSheetQueueBinding
import com.example.presentation.MainViewModel
import com.example.ui.adapter.QueueAdapter
import com.example.ui.common.ArtworkBinder
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.GlassDialog
import com.example.ui.glass.GlassSheet
import kotlinx.coroutines.launch

class QueueBottomSheetDialogFragment : GlassSheet() {

    private var _binding: BottomSheetQueueBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()
    private lateinit var queueAdapter: QueueAdapter
    private lateinit var touchHelper: ItemTouchHelper

    private var upcomingStartIndex = 0
    private var dragStartPos = -1
    private var dragCurrentPos = -1
    private var lastQueueRenderKey: String? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetQueueBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        queueAdapter = QueueAdapter(
            artworkCache = viewModel.artworkCache,
            onSelectIndex = { adapterPos ->
                viewModel.jumpToQueueIndex(upcomingStartIndex + adapterPos)
            },
            onRemove = { adapterPos ->
                viewModel.removeFromQueue(upcomingStartIndex + adapterPos)
            },
            onStartDrag = { holder -> touchHelper.startDrag(holder) }
        )

        touchHelper = ItemTouchHelper(
            object : ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP or ItemTouchHelper.DOWN,
                ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
            ) {
                override fun onMove(
                    recyclerView: RecyclerView,
                    viewHolder: RecyclerView.ViewHolder,
                    target: RecyclerView.ViewHolder
                ): Boolean {
                    val from = viewHolder.bindingAdapterPosition
                    val to = target.bindingAdapterPosition
                    if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) {
                        return false
                    }
                    if (dragStartPos == -1) dragStartPos = from
                    dragCurrentPos = to
                    queueAdapter.notifyItemMoved(from, to)
                    return true
                }

                override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                    val pos = viewHolder.bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) {
                        viewModel.removeFromQueue(upcomingStartIndex + pos)
                    }
                }

                override fun clearView(
                    recyclerView: RecyclerView,
                    viewHolder: RecyclerView.ViewHolder
                ) {
                    super.clearView(recyclerView, viewHolder)
                    if (dragStartPos != -1 && dragCurrentPos != -1 && dragStartPos != dragCurrentPos) {
                        viewModel.moveQueueItem(
                            upcomingStartIndex + dragStartPos,
                            upcomingStartIndex + dragCurrentPos
                        )
                    }
                    dragStartPos = -1
                    dragCurrentPos = -1
                }
            }
        )

        binding.rvQueue.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = queueAdapter
        }
        touchHelper.attachToRecyclerView(binding.rvQueue)

        binding.btnQueueMore.setOnClickListener { anchor ->
            PopupMenu(requireContext(), anchor).apply {
                menu.add(0, 1, 0, "Mezclar siguientes")
                menu.add(0, 2, 1, "Limpiar siguientes")
                menu.add(0, 3, 2, "Guardar cola como playlist")
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> { viewModel.shuffleUpcomingQueue(); true }
                        2 -> {
                            val upcomingCount = (viewModel.playbackState.value.queue.size - upcomingStartIndex)
                                .coerceAtLeast(0)
                            if (upcomingCount > 1) {
                                GlassDialog.builder(requireContext())
                                    .setTitle("Limpiar siguientes")
                                    .setMessage("¿Quitar las próximas $upcomingCount canciones de la cola actual?")
                                    .setNegativeButton("Cancelar", null)
                                    .setPositiveButton("Limpiar") { _, _ ->
                                        viewModel.clearUpcomingQueue()
                                    }
                                    .show()
                            } else {
                                viewModel.clearUpcomingQueue()
                            }
                            true
                        }
                        3 -> {
                            val queueTracks = viewModel.playbackState.value.queue
                            if (queueTracks.isNotEmpty()) {
                                ArtworkBinder.showPlaylistNameDialog(
                                    context = requireContext(),
                                    title = "Guardar cola como playlist",
                                    confirmLabel = "Guardar"
                                ) { name ->
                                    viewModel.createPlaylistAndAddTracks(
                                        name = name,
                                        trackUris = queueTracks.map { it.contentUri }
                                    )
                                }
                            }
                            true
                        }
                        else -> false
                    }
                }
                show()
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.engineSpec.collect { spec ->
                        val tier = AuroraGlassTier.fromEngineMode(spec.mode)
                        queueAdapter.glassTier = tier
                        queueAdapter.allowArtwork = spec.artworkAllowed
                        binding.btnQueueMore.glassTier = tier
                        binding.queueNowPlayingCard.glassTier = tier
                        lastQueueRenderKey = null
                    }
                }
                launch {
                    viewModel.prefs.collect {
                        binding.queueNowPlayingCard.refreshPersonalization()
                        binding.btnQueueMore.refreshPersonalization()
                    }
                }
                launch {
                    viewModel.playbackState.collect { pb ->
                        val current = pb.currentTrack
                        val allowArt = viewModel.engineSpec.value.artworkAllowed
                        val queueSig = pb.queue.joinToString("|") { it.contentUri }
                        val renderKey = "${current?.contentUri}|${pb.currentIndex}|${pb.isPlaying}|$allowArt|$queueSig"
                        if (lastQueueRenderKey == renderKey) return@collect
                        lastQueueRenderKey = renderKey

                        if (current != null && pb.currentIndex in pb.queue.indices) {
                            upcomingStartIndex = pb.currentIndex + 1
                            binding.queueNowPlayingCard.visibility = View.VISIBLE
                            binding.queueCurrentTitle.text = current.title
                            binding.queueCurrentArtist.text = "${current.artist} · ${current.album}"
                            binding.queueCurrentIndicator.setImageResource(
                                if (pb.isPlaying) R.drawable.ic_pause else R.drawable.ic_music_note
                            )
                            binding.queueCurrentArtwork.bindSingle(
                                trackUri = current.contentUri,
                                artworkUri = current.artworkUri,
                                artworkCache = viewModel.artworkCache,
                                allowArtwork = allowArt,
                                targetPx = 128
                            )
                            val upcoming = pb.queue.drop(upcomingStartIndex)
                            if (dragStartPos == -1) {
                                queueAdapter.submitList(upcoming)
                            }
                            binding.queueEmptyUpcoming.visibility =
                                if (upcoming.isEmpty()) View.VISIBLE else View.GONE
                            binding.queueHeaderSubtitle.text =
                                "${upcoming.size} siguientes · Desliza para quitar o arrastra ≡"
                        } else {
                            upcomingStartIndex = 0
                            binding.queueNowPlayingCard.visibility = View.GONE
                            if (dragStartPos == -1) {
                                queueAdapter.submitList(pb.queue)
                            }
                            binding.queueEmptyUpcoming.visibility =
                                if (pb.queue.isEmpty()) View.VISIBLE else View.GONE
                            binding.queueHeaderSubtitle.text =
                                "${pb.queue.size} canciones en cola"
                        }
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
