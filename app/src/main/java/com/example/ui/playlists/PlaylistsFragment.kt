package com.example.ui.playlists

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import com.example.R
import com.example.databinding.FragmentPlaylistsBinding
import com.example.presentation.MainViewModel
import com.example.ui.adapter.PlaylistAdapter
import com.example.ui.adapter.VideoCollectionAdapter
import com.example.ui.common.ArtworkBinder
import com.example.ui.common.AuroraHostNavigator
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.GlassDialog
import com.example.ui.video.VideoArtworkBinder
import kotlinx.coroutines.launch

class PlaylistsFragment : Fragment() {

    private var _binding: FragmentPlaylistsBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()

    private lateinit var musicAdapter: PlaylistAdapter
    private lateinit var videoAdapter: VideoCollectionAdapter
    private var showingVideoCollections: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showingVideoCollections = savedInstanceState?.getBoolean(STATE_SHOW_VIDEO)
            ?: arguments?.getBoolean(ARG_SHOW_VIDEO, false)
            ?: false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SHOW_VIDEO, showingVideoCollections)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentPlaylistsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val navigator = activity as? AuroraHostNavigator

        musicAdapter = PlaylistAdapter(
            artworkCache = viewModel.artworkCache,
            onOpen = { pl -> navigator?.openPlaylistDetailScreen(pl.id) },
            onPlay = { pl -> if (pl.tracks.isNotEmpty()) viewModel.playTracks(pl.tracks, 0) },
            onShuffle = { pl -> if (pl.tracks.isNotEmpty()) viewModel.playTracks(pl.tracks.shuffled(), 0) },
            onAddToQueue = { pl -> if (pl.tracks.isNotEmpty()) viewModel.addTracksToQueueEnd(pl.tracks) },
            onRename = { pl ->
                ArtworkBinder.showPlaylistNameDialog(
                    context = requireContext(),
                    title = "Renombrar playlist",
                    initialName = pl.name,
                    confirmLabel = "Renombrar"
                ) { newName ->
                    viewModel.renamePlaylist(pl.id, newName)
                }
            },
            onDelete = { pl ->
                GlassDialog.builder(requireContext())
                    .setTitle("Eliminar lista")
                    .setMessage("¿Eliminar '${pl.name}' de tu biblioteca local?")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Eliminar") { _, _ ->
                        viewModel.deletePlaylist(pl.id)
                    }
                    .show()
            }
        )

        videoAdapter = VideoCollectionAdapter(
            artworkCache = viewModel.artworkCache,
            onOpen = { col -> navigator?.openVideoCollectionDetailScreen(col.id) },
            onPlay = { col ->
                val first = col.videos.firstOrNull() ?: return@VideoCollectionAdapter
                navigator?.openVideoPlayer(first, startFromBeginning = false, queue = col.videos)
            },
            onShuffle = { col ->
                val shuffled = col.videos.shuffled()
                val first = shuffled.firstOrNull() ?: return@VideoCollectionAdapter
                navigator?.openVideoPlayer(first, startFromBeginning = true, queue = shuffled)
            },
            onRename = { col ->
                VideoArtworkBinder.showCollectionNameDialog(
                    context = requireContext(),
                    title = "Renombrar colección",
                    initialName = col.name,
                    confirmLabel = "Renombrar"
                ) { newName ->
                    viewModel.renameVideoCollection(col.id, newName)
                }
            },
            onDelete = { col ->
                GlassDialog.builder(requireContext())
                    .setTitle("Eliminar colección")
                    .setMessage("¿Eliminar la colección «${col.name}»? Tus archivos de vídeo locales no se borrarán.")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Eliminar") { _, _ ->
                        viewModel.deleteVideoCollection(col.id)
                    }
                    .show()
            }
        )

        val spanCount = if (resources.configuration.screenWidthDp >= 600) 3 else 2
        binding.rvPlaylists.apply {
            layoutManager = GridLayoutManager(requireContext(), spanCount)
            this.adapter = if (showingVideoCollections) videoAdapter else musicAdapter
        }

        binding.tabCollectionsMusic.setOnClickListener { selectCollectionsTab(showVideo = false) }
        binding.tabCollectionsVideo.setOnClickListener { selectCollectionsTab(showVideo = true) }

        val openCreateDialog = {
            if (showingVideoCollections) {
                VideoArtworkBinder.showCollectionNameDialog(
                    context = requireContext(),
                    title = "Nueva colección de vídeo",
                    confirmLabel = "Crear"
                ) { name ->
                    viewModel.createVideoCollection(name)
                }
            } else {
                ArtworkBinder.showPlaylistNameDialog(
                    context = requireContext(),
                    title = "Nueva playlist",
                    confirmLabel = "Crear"
                ) { name ->
                    viewModel.createPlaylist(name)
                }
            }
        }
        binding.btnCreatePlaylist.setOnClickListener { openCreateDialog() }
        binding.btnCreateFirstPlaylist.setOnClickListener { openCreateDialog() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.engineSpec.collect { spec ->
                        val tier = AuroraGlassTier.fromEngineMode(spec.mode)
                        musicAdapter.glassTier = tier
                        musicAdapter.allowArtwork = spec.artworkAllowed
                        videoAdapter.glassTier = tier
                        videoAdapter.allowArtwork = spec.artworkAllowed
                        binding.tabCollectionsMusic.glassTier = tier
                        binding.tabCollectionsVideo.glassTier = tier
                        binding.btnCreatePlaylist.glassTier = tier
                        binding.playlistsEmptyCard.glassTier = tier
                        binding.btnCreateFirstPlaylist.glassTier = tier
                    }
                }
                launch {
                    viewModel.prefs.collect {
                        binding.tabCollectionsMusic.refreshPersonalization()
                        binding.tabCollectionsVideo.refreshPersonalization()
                        binding.btnCreatePlaylist.refreshPersonalization()
                        binding.playlistsEmptyCard.refreshPersonalization()
                        binding.btnCreateFirstPlaylist.refreshPersonalization()
                    }
                }
                launch {
                    viewModel.bottomChromeInsetPx.collect { insetPx ->
                        val minPad = ArtworkBinder.dp(requireContext(), 96)
                        val chromeBase = maxOf(insetPx, minPad)
                        val lp = binding.btnCreatePlaylist.layoutParams as? ViewGroup.MarginLayoutParams
                        if (lp != null) {
                            lp.bottomMargin = chromeBase + ArtworkBinder.dp(requireContext(), 10)
                            binding.btnCreatePlaylist.layoutParams = lp
                        }
                        binding.rvPlaylists.setPadding(
                            ArtworkBinder.dp(requireContext(), 10),
                            0,
                            ArtworkBinder.dp(requireContext(), 10),
                            chromeBase + ArtworkBinder.dp(requireContext(), 74)
                        )
                    }
                }
                launch {
                    viewModel.playlists.collect { list ->
                        musicAdapter.submitList(list)
                        if (!showingVideoCollections) renderActiveSection()
                    }
                }
                launch {
                    viewModel.videoCollections.collect { list ->
                        videoAdapter.submitList(list)
                        if (showingVideoCollections) renderActiveSection()
                    }
                }
            }
        }

        renderActiveSection()
    }

    fun selectCollectionsTab(showVideo: Boolean) {
        if (showingVideoCollections == showVideo && _binding != null) {
            renderActiveSection()
            return
        }
        showingVideoCollections = showVideo
        if (_binding != null) {
            renderActiveSection()
        }
    }

    private fun renderActiveSection() {
        if (_binding == null) return

        binding.tabCollectionsMusic.isSelected = !showingVideoCollections
        binding.tabCollectionsVideo.isSelected = showingVideoCollections

        val targetAdapter = if (showingVideoCollections) videoAdapter else musicAdapter
        if (binding.rvPlaylists.adapter !== targetAdapter) {
            binding.rvPlaylists.adapter = targetAdapter
        }

        if (showingVideoCollections) {
            val cols = viewModel.videoCollections.value
            videoAdapter.submitList(cols)
            binding.playlistsSubtitle.text =
                if (cols.size == 1) "1 colección" else "${cols.size} colecciones"
            binding.playlistsEmptyIcon.setImageResource(R.drawable.ic_video)
            binding.playlistsEmpty.text =
                "Agrupa tus vídeos locales por series, clases o eventos sin duplicar archivos."
            binding.btnCreateFirstPlaylist.setText("Crear primera colección")
            binding.btnCreatePlaylist.setText("Nueva colección")
            binding.btnCreatePlaylist.contentDescription = "Crear nueva colección de vídeo"
            binding.playlistsEmptyCard.visibility = if (cols.isEmpty()) View.VISIBLE else View.GONE
        } else {
            val lists = viewModel.playlists.value
            musicAdapter.submitList(lists)
            binding.playlistsSubtitle.text =
                if (lists.size == 1) "1 lista guardada" else "${lists.size} listas guardadas"
            binding.playlistsEmptyIcon.setImageResource(R.drawable.ic_playlists)
            binding.playlistsEmpty.text =
                "Crea tu primera playlist local. Todo se guarda en tu dispositivo sin usar red."
            binding.btnCreateFirstPlaylist.setText("Crear primera playlist")
            binding.btnCreatePlaylist.setText("Nueva lista")
            binding.btnCreatePlaylist.contentDescription = "Crear nueva playlist"
            binding.playlistsEmptyCard.visibility = if (lists.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val ARG_SHOW_VIDEO = "show_video_collections"
        private const val STATE_SHOW_VIDEO = "state_show_video_collections"

        fun newInstance(showVideoCollections: Boolean = false): PlaylistsFragment {
            return PlaylistsFragment().apply {
                arguments = Bundle().apply { putBoolean(ARG_SHOW_VIDEO, showVideoCollections) }
            }
        }
    }
}
