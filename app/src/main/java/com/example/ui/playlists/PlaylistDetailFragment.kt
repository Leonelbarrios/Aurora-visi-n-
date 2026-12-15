package com.example.ui.playlists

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
import com.example.databinding.FragmentPlaylistDetailBinding
import com.example.domain.model.Playlist
import com.example.presentation.MainViewModel
import com.example.ui.adapter.QueueAdapter
import com.example.ui.common.ArtworkBinder
import com.example.ui.common.AuroraHostNavigator
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.GlassDialog
import kotlinx.coroutines.launch

class PlaylistDetailFragment : Fragment() {

    private var _binding: FragmentPlaylistDetailBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()

    private lateinit var queueAdapter: QueueAdapter
    private lateinit var touchHelper: ItemTouchHelper
    private var playlistId: Long = -1L
    private var activePlaylist: Playlist? = null
    private var dragStartPos = -1
    private var dragCurrentPos = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        playlistId = arguments?.getLong(ARG_PLAYLIST_ID, -1L) ?: -1L
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentPlaylistDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val navigator = activity as? AuroraHostNavigator

        queueAdapter = QueueAdapter(
            onSelectIndex = { index ->
                activePlaylist?.tracks?.let { tracks ->
                    viewModel.playTracks(tracks, index)
                }
            },
            onMoveUp = { index ->
                if (index > 0) viewModel.reorderPlaylistTrack(playlistId, index, index - 1)
            },
            onMoveDown = { index ->
                viewModel.reorderPlaylistTrack(playlistId, index, index + 1)
            },
            onRemove = { index ->
                val track = activePlaylist?.tracks?.getOrNull(index) ?: return@QueueAdapter
                viewModel.removeTrackFromPlaylist(playlistId, track.contentUri)
            },
            onStartDrag = { holder -> touchHelper.startDrag(holder) },
            artworkCache = viewModel.artworkCache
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
                    queueAdapter.notifyItemMoved(from, to)
                    return true
                }

                override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                    val pos = viewHolder.bindingAdapterPosition
                    val track = activePlaylist?.tracks?.getOrNull(pos) ?: return
                    viewModel.removeTrackFromPlaylist(playlistId, track.contentUri)
                }

                override fun clearView(
                    recyclerView: RecyclerView,
                    viewHolder: RecyclerView.ViewHolder
                ) {
                    super.clearView(recyclerView, viewHolder)
                    if (dragStartPos != -1 && dragCurrentPos != -1 && dragStartPos != dragCurrentPos) {
                        viewModel.reorderPlaylistTrack(playlistId, dragStartPos, dragCurrentPos)
                    }
                    dragStartPos = -1
                    dragCurrentPos = -1
                }
            }
        )

        binding.rvPlaylistTracks.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = queueAdapter
            setPadding(0, 0, 0, ArtworkBinder.dp(requireContext(), 24))
        }
        touchHelper.attachToRecyclerView(binding.rvPlaylistTracks)

        binding.btnDetailBack.setOnClickListener { navigator?.navigateBack() }
        binding.btnDetailPlay.setOnClickListener {
            activePlaylist?.tracks?.let { if (it.isNotEmpty()) viewModel.playTracks(it, 0) }
        }
        binding.btnDetailShuffle.setOnClickListener {
            activePlaylist?.tracks?.let {
                if (it.isNotEmpty()) viewModel.playTracks(it.shuffled(), 0)
            }
        }
        binding.btnDetailAddTracks.setOnClickListener { showAddTrackPicker() }
        binding.btnDetailMore.setOnClickListener { anchor ->
            val pl = activePlaylist ?: return@setOnClickListener
            PopupMenu(requireContext(), anchor).apply {
                menu.add(0, 1, 0, "Añadir a la cola")
                menu.add(0, 2, 1, "Renombrar playlist")
                menu.add(0, 3, 2, "Eliminar playlist")
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> {
                            if (pl.tracks.isNotEmpty()) viewModel.addTracksToQueueEnd(pl.tracks)
                            true
                        }
                        2 -> {
                            ArtworkBinder.showPlaylistNameDialog(
                                context = requireContext(),
                                title = "Renombrar playlist",
                                initialName = pl.name,
                                confirmLabel = "Renombrar"
                            ) { newName ->
                                viewModel.renamePlaylist(pl.id, newName)
                            }
                            true
                        }
                        3 -> {
                            GlassDialog.builder(requireContext())
                                .setTitle("Eliminar lista")
                                .setMessage("¿Eliminar '${pl.name}' de tu biblioteca local?")
                                .setNegativeButton("Cancelar", null)
                                .setPositiveButton("Eliminar") { _, _ ->
                                    viewModel.deletePlaylist(pl.id)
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
                        queueAdapter.glassTier = tier
                        queueAdapter.allowArtwork = spec.artworkAllowed
                        binding.btnDetailBack.glassTier = tier
                        binding.btnDetailMore.glassTier = tier
                        binding.btnDetailAddTracks.glassTier = tier
                        binding.btnDetailPlay.glassTier = tier
                        binding.btnDetailShuffle.glassTier = tier
                        com.example.ui.common.AuroraPersonalizationRuntime.applyBackdrop(
                            binding.playlistDetailRoot,
                            spec.mode,
                            viewModel.prefs.value.backdropStyle
                        )
                    }
                }
                launch {
                    viewModel.prefs.collect { prefs ->
                        com.example.ui.common.AuroraPersonalizationRuntime.applyBackdrop(
                            binding.playlistDetailRoot,
                            viewModel.engineSpec.value.mode,
                            prefs.backdropStyle
                        )
                        binding.btnDetailBack.refreshPersonalization()
                        binding.btnDetailMore.refreshPersonalization()
                        binding.btnDetailAddTracks.refreshPersonalization()
                        binding.btnDetailPlay.refreshPersonalization()
                        binding.btnDetailShuffle.refreshPersonalization()
                    }
                }
                launch {
                    viewModel.playlists.collect { list ->
                        val pl = list.firstOrNull { it.id == playlistId }
                        activePlaylist = pl
                        if (pl != null) {
                            binding.detailPlaylistName.text = pl.name
                            binding.detailPlaylistMeta.text = "${pl.tracks.size} canciones · Desliza para quitar"
                            if (dragStartPos == -1) {
                                queueAdapter.submitList(pl.tracks)
                            }
                            binding.detailEmptyText.visibility =
                                if (pl.tracks.isEmpty()) View.VISIBLE else View.GONE
                        }
                    }
                }
                launch {
                    viewModel.playbackState.collect { pb ->
                        queueAdapter.currentTrackUri = pb.currentTrack?.contentUri
                    }
                }
            }
        }
    }

    private fun showAddTrackPicker() {
        val currentUris = activePlaylist?.tracks?.map { it.contentUri }?.toSet() ?: emptySet()
        val candidates = viewModel.allTracks.value.filterNot { it.contentUri in currentUris }
        if (candidates.isEmpty()) {
            GlassDialog.builder(requireContext())
                .setTitle("Sin canciones disponibles")
                .setMessage("Todas tus canciones locales ya están en esta playlist.")
                .setPositiveButton("Entendido", null)
                .show()
            return
        }
        val labels = candidates.map { "${it.title} — ${it.artist}" }.toTypedArray()
        GlassDialog.builder(requireContext())
            .setTitle("Añadir pista a ${activePlaylist?.name.orEmpty()}")
            .setItems(labels) { _, which ->
                viewModel.addTrackToPlaylist(playlistId, candidates[which].contentUri)
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val ARG_PLAYLIST_ID = "playlist_id"

        fun newInstance(playlistId: Long): PlaylistDetailFragment {
            return PlaylistDetailFragment().apply {
                arguments = Bundle().apply { putLong(ARG_PLAYLIST_ID, playlistId) }
            }
        }
    }
}
