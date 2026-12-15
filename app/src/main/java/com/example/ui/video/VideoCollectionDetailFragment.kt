package com.example.ui.video

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.core.FormatUtils
import com.example.databinding.FragmentVideoCollectionDetailBinding
import com.example.domain.model.VideoCollection
import com.example.presentation.MainViewModel
import com.example.ui.adapter.VideoCollectionItemAdapter
import com.example.ui.common.ArtworkBinder
import com.example.ui.common.AuroraHostNavigator
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.GlassDialog
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch

class VideoCollectionDetailFragment : Fragment() {

    private var _binding: FragmentVideoCollectionDetailBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()

    private lateinit var itemAdapter: VideoCollectionItemAdapter
    private lateinit var touchHelper: ItemTouchHelper
    private var collectionId: Long = -1L
    private var activeCollection: VideoCollection? = null
    private var dragStartPos = -1
    private var dragCurrentPos = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        collectionId = arguments?.getLong(ARG_COLLECTION_ID, -1L) ?: -1L
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentVideoCollectionDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val navigator = activity as? AuroraHostNavigator

        itemAdapter = VideoCollectionItemAdapter(
            artworkCache = viewModel.artworkCache,
            onSelectIndex = { index ->
                val list = activeCollection?.videos ?: return@VideoCollectionItemAdapter
                val chosen = list.getOrNull(index) ?: return@VideoCollectionItemAdapter
                navigator?.openVideoPlayer(chosen, startFromBeginning = false, queue = list)
            },
            onRemove = { index ->
                val video = activeCollection?.videos?.getOrNull(index) ?: return@VideoCollectionItemAdapter
                viewModel.removeVideoFromCollection(collectionId, video.contentUri)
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
                    if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                    if (dragStartPos == -1) dragStartPos = from
                    dragCurrentPos = to
                    itemAdapter.notifyItemMoved(from, to)
                    return true
                }

                override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                    val pos = viewHolder.bindingAdapterPosition
                    val video = activeCollection?.videos?.getOrNull(pos) ?: return
                    viewModel.removeVideoFromCollection(collectionId, video.contentUri)
                }

                override fun clearView(
                    recyclerView: RecyclerView,
                    viewHolder: RecyclerView.ViewHolder
                ) {
                    super.clearView(recyclerView, viewHolder)
                    if (dragStartPos != -1 && dragCurrentPos != -1 && dragStartPos != dragCurrentPos) {
                        viewModel.reorderVideoCollectionItem(collectionId, dragStartPos, dragCurrentPos)
                    }
                    dragStartPos = -1
                    dragCurrentPos = -1
                }
            }
        )

        binding.rvVcolVideos.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = itemAdapter
            setPadding(0, 0, 0, ArtworkBinder.dp(requireContext(), 24))
        }
        touchHelper.attachToRecyclerView(binding.rvVcolVideos)

        binding.btnVcolDetailBack.setOnClickListener { navigator?.navigateBack() }
        binding.btnVcolDetailPlay.setOnClickListener {
            val list = activeCollection?.videos.orEmpty()
            val first = list.firstOrNull() ?: return@setOnClickListener
            navigator?.openVideoPlayer(first, startFromBeginning = false, queue = list)
        }
        binding.btnVcolDetailShuffle.setOnClickListener {
            val list = activeCollection?.videos.orEmpty()
            if (list.isEmpty()) return@setOnClickListener
            val shuffled = list.shuffled()
            navigator?.openVideoPlayer(shuffled.first(), startFromBeginning = true, queue = shuffled)
        }
        binding.btnVcolDetailAdd.setOnClickListener { showAddVideosPicker() }
        binding.btnVcolDetailMore.setOnClickListener { anchor ->
            val col = activeCollection ?: return@setOnClickListener
            PopupMenu(requireContext(), anchor).apply {
                menu.add(0, 1, 0, "Renombrar colección")
                menu.add(0, 2, 1, "Eliminar colección")
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> {
                            VideoArtworkBinder.showCollectionNameDialog(
                                context = requireContext(),
                                title = "Renombrar colección",
                                initialName = col.name,
                                confirmLabel = "Renombrar"
                            ) { newName ->
                                viewModel.renameVideoCollection(col.id, newName)
                            }
                            true
                        }
                        2 -> {
                            GlassDialog.builder(requireContext())
                                .setTitle("Eliminar colección")
                                .setMessage("¿Eliminar la colección «${col.name}»? Tus archivos locales permanecerán intactos.")
                                .setNegativeButton("Cancelar", null)
                                .setPositiveButton("Eliminar") { _, _ ->
                                    viewModel.deleteVideoCollection(col.id)
                                    navigator?.navigateBack()
                                }
                                .show()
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
                        itemAdapter.glassTier = tier
                        itemAdapter.allowArtwork = spec.artworkAllowed
                        binding.btnVcolDetailBack.glassTier = tier
                        binding.btnVcolDetailMore.glassTier = tier
                        binding.btnVcolDetailAdd.glassTier = tier
                        binding.btnVcolDetailPlay.glassTier = tier
                        binding.btnVcolDetailShuffle.glassTier = tier
                        com.example.ui.common.AuroraPersonalizationRuntime.applyBackdrop(
                            binding.videoColDetailRoot,
                            spec.mode,
                            viewModel.prefs.value.backdropStyle
                        )
                    }
                }
                launch {
                    viewModel.prefs.collect { prefs ->
                        com.example.ui.common.AuroraPersonalizationRuntime.applyBackdrop(
                            binding.videoColDetailRoot,
                            viewModel.engineSpec.value.mode,
                            prefs.backdropStyle
                        )
                        binding.btnVcolDetailBack.refreshPersonalization()
                        binding.btnVcolDetailMore.refreshPersonalization()
                        binding.btnVcolDetailAdd.refreshPersonalization()
                        binding.btnVcolDetailPlay.refreshPersonalization()
                        binding.btnVcolDetailShuffle.refreshPersonalization()
                    }
                }
                launch {
                    viewModel.videoCollections.collect { list ->
                        val col = list.firstOrNull { it.id == collectionId }
                        activeCollection = col
                        if (col != null) {
                            binding.detailVcolName.text = col.name
                            val countLabel = if (col.videos.size == 1) "1 vídeo" else "${col.videos.size} vídeos"
                            binding.detailVcolMeta.text = "$countLabel · Arrastra o desliza"
                            if (dragStartPos == -1) {
                                itemAdapter.submitList(col.videos)
                            }
                            binding.detailVcolEmptyText.visibility =
                                if (col.videos.isEmpty()) View.VISIBLE else View.GONE
                        }
                    }
                }
            }
        }
    }

    private fun showAddVideosPicker() {
        val currentUris = activeCollection?.videos?.map { it.contentUri }?.toSet() ?: emptySet()
        val candidates = viewModel.allVideos.value.filterNot { it.contentUri in currentUris }
        if (candidates.isEmpty()) {
            GlassDialog.builder(requireContext())
                .setTitle("Sin vídeos disponibles")
                .setMessage("Todos tus vídeos locales ya forman parte de esta colección o no hay vídeos escaneados aún.")
                .setPositiveButton("Entendido", null)
                .show()
            return
        }

        val labels = candidates.map { video ->
            val dur = if (video.durationMs > 0L) " (${FormatUtils.formatDuration(video.durationMs)})" else ""
            "${video.title}$dur"
        }.toTypedArray()
        val checked = BooleanArray(candidates.size) { false }

        GlassDialog.builder(requireContext())
            .setTitle("Añadir vídeos a ${activeCollection?.name.orEmpty()}")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Añadir") { _, _ ->
                val selectedUris = candidates.filterIndexed { index, _ -> checked[index] }
                    .map { it.contentUri }
                if (selectedUris.isNotEmpty()) {
                    viewModel.addVideosToCollection(collectionId, selectedUris)
                    if (_binding != null) {
                        val msg = if (selectedUris.size == 1) {
                            "1 vídeo añadido a la colección"
                        } else {
                            "${selectedUris.size} vídeos añadidos a la colección"
                        }
                        Snackbar.make(binding.root, msg, Snackbar.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val ARG_COLLECTION_ID = "video_collection_id"

        fun newInstance(collectionId: Long): VideoCollectionDetailFragment {
            return VideoCollectionDetailFragment().apply {
                arguments = Bundle().apply { putLong(ARG_COLLECTION_ID, collectionId) }
            }
        }
    }
}
