package com.example.ui.search

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.R
import com.example.databinding.FragmentSearchBinding
import com.example.presentation.MainViewModel
import com.example.ui.adapter.LibraryGroupItem
import com.example.ui.adapter.SearchResultsAdapter
import com.example.ui.adapter.SearchUiItem
import com.example.ui.common.ArtworkBinder
import com.example.ui.common.AuroraHostNavigator
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.GlassDialog
import com.example.ui.video.VideoArtworkBinder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class SearchFragment : Fragment() {

    private enum class SearchFilter {
        ALL, TRACKS, VIDEOS, ALBUMS, ARTISTS, FOLDERS, COLLECTIONS
    }

    private var _binding: FragmentSearchBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()

    private lateinit var resultsAdapter: SearchResultsAdapter
    private lateinit var historyAdapter: com.example.ui.adapter.SearchHistoryAdapter
    private var activeFilter: SearchFilter = SearchFilter.ALL
    private var debounceJob: Job? = null
    private var searchAlbumsByGroupId = emptyMap<String, com.example.domain.model.AlbumGroup>()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSearchBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val navigator = activity as? AuroraHostNavigator

        resultsAdapter = SearchResultsAdapter(
            artworkCache = viewModel.artworkCache,
            onGroupClick = { item ->
                recordCurrentQueryIfActive()
                when {
                    item.id.startsWith("search_pl_") -> {
                        val id = item.id.removePrefix("search_pl_").toLongOrNull()
                        if (id != null) navigator?.openPlaylistDetailScreen(id)
                    }
                    item.id.startsWith("search_album_") -> {
                        val album = searchAlbumsByGroupId[item.id]
                        if (album != null && navigator != null) {
                            navigator.openLibraryAlbumGroup(album.name, album.id)
                        } else if (item.tracks.isNotEmpty()) {
                            viewModel.playTracks(item.tracks, 0)
                        }
                    }
                    item.id.startsWith("search_artist_") -> {
                        if (navigator != null) {
                            navigator.openLibraryArtistGroup(item.title)
                        } else if (item.tracks.isNotEmpty()) {
                            viewModel.playTracks(item.tracks, 0)
                        }
                    }
                    item.id.startsWith("search_folder_") -> {
                        if (navigator != null) {
                            navigator.openLibraryFolders()
                        } else if (item.tracks.isNotEmpty()) {
                            viewModel.playTracks(item.tracks, 0)
                        }
                    }
                    item.tracks.isNotEmpty() -> viewModel.playTracks(item.tracks, 0)
                }
            },
            onGroupPlay = { item ->
                recordCurrentQueryIfActive()
                if (item.tracks.isNotEmpty()) viewModel.playTracks(item.tracks, 0)
            },
            onTrackClick = { track ->
                recordCurrentQueryIfActive()
                val list = viewModel.searchResults.value.tracks
                val idx = list.indexOfFirst { it.contentUri == track.contentUri }.coerceAtLeast(0)
                viewModel.playTracks(list, idx)
            },
            onToggleFavorite = { track -> viewModel.toggleFavorite(track.contentUri) },
            onPlayNext = { track -> viewModel.addToQueueNext(track) },
            onAddToQueueEnd = { track -> viewModel.addToQueueEnd(track) },
            onShowTrackInfo = { track ->
                ArtworkBinder.showTrackInfoDialog(requireContext(), track) {
                    viewModel.evictTrackArtwork(track)
                }
            },
            onGoToAlbum = { track -> navigator?.openLibraryAlbumGroup(track.album, track.albumId) },
            onGoToArtist = { track -> navigator?.openLibraryArtistGroup(track.artist) },
            onAddToPlaylist = { track ->
                ArtworkBinder.showAddToPlaylistSheet(
                    context = requireContext(),
                    track = track,
                    playlists = viewModel.playlists.value,
                    onSelectPlaylist = { id -> viewModel.addTrackToPlaylist(id, track.contentUri) },
                    onCreateNewPlaylist = { name ->
                        viewModel.createPlaylistAndAddTrack(name, track.contentUri)
                    }
                )
            },
            onVideoClick = { video ->
                recordCurrentQueryIfActive()
                val queue = viewModel.searchResults.value.videos.ifEmpty { listOf(video) }
                navigator?.openVideoPlayer(video, startFromBeginning = false, queue = queue)
            },
            onVideoPlayFromStart = { video ->
                recordCurrentQueryIfActive()
                val queue = viewModel.searchResults.value.videos.ifEmpty { listOf(video) }
                navigator?.openVideoPlayer(video, startFromBeginning = true, queue = queue)
            },
            onVideoToggleFavorite = { video -> viewModel.toggleFavoriteVideo(video) },
            onVideoAddToCollection = { video ->
                VideoArtworkBinder.showAddToCollectionSheet(
                    context = requireContext(),
                    video = video,
                    collections = viewModel.videoCollections.value,
                    onSelectCollection = { colId ->
                        viewModel.addVideoToCollection(colId, video.contentUri)
                        Snackbar.make(binding.root, "Añadido a la colección", Snackbar.LENGTH_SHORT).show()
                    },
                    onCreateNewCollection = { name ->
                        viewModel.createVideoCollectionAndAddVideo(name, video.contentUri)
                        Snackbar.make(binding.root, "Colección «$name» creada", Snackbar.LENGTH_SHORT).show()
                    }
                )
            },
            onVideoShowInfo = { video ->
                VideoArtworkBinder.showVideoInfoDialog(requireContext(), video) {
                    viewModel.evictVideoThumbnail(video.contentUri)
                }
            },
            onVideoShare = { video ->
                VideoArtworkBinder.shareVideo(requireContext(), video)
            },
            onVideoDelete = { video ->
                GlassDialog.builder(requireContext())
                    .setTitle("Eliminar desde Vídeos")
                    .setMessage("Para eliminar «${video.title}» de tu dispositivo, ábrelo desde la pestaña Vídeos.")
                    .setPositiveButton("Ir a Vídeos") { _, _ -> navigator?.openVideosScreen() }
                    .setNegativeButton("Cerrar", null)
                    .show()
            },
            onVideoCollectionOpen = { col ->
                navigator?.openVideoCollectionDetailScreen(col.id)
            },
            onVideoCollectionPlay = { col ->
                val first = col.videos.firstOrNull() ?: return@SearchResultsAdapter
                navigator?.openVideoPlayer(first, startFromBeginning = false, queue = col.videos)
            }
        )

        binding.rvSearchResults.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = resultsAdapter
        }

        historyAdapter = com.example.ui.adapter.SearchHistoryAdapter(
            onSelect = { histQuery ->
                debounceJob?.cancel()
                binding.searchEditText.setText(histQuery)
                binding.searchEditText.setSelection(histQuery.length)
                viewModel.updateSearchQuery(histQuery)
                viewModel.addSearchHistory(histQuery)
            },
            onRemove = { histQuery ->
                viewModel.removeSearchHistoryItem(histQuery)
            }
        )
        binding.rvSearchHistory.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = historyAdapter
        }
        binding.btnSearchHistoryClear.setOnClickListener {
            viewModel.clearSearchHistory()
        }

        val currentQuery = viewModel.searchQuery.value
        if (binding.searchEditText.text?.toString() != currentQuery) {
            binding.searchEditText.setText(currentQuery)
        }
        binding.btnSearchClear.visibility = if (currentQuery.isEmpty()) View.GONE else View.VISIBLE

        binding.searchEditText.doAfterTextChanged { text ->
            val str = text?.toString().orEmpty()
            binding.btnSearchClear.visibility = if (str.isEmpty()) View.GONE else View.VISIBLE
            debounceJob?.cancel()
            if (str.isEmpty()) {
                viewModel.updateSearchQuery("")
            } else {
                debounceJob = viewLifecycleOwner.lifecycleScope.launch {
                    delay(SEARCH_DEBOUNCE_MS)
                    viewModel.updateSearchQuery(str)
                }
            }
        }
        binding.searchEditText.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                debounceJob?.cancel()
                val submitted = v.text?.toString().orEmpty()
                viewModel.updateSearchQuery(submitted)
                if (submitted.isNotBlank()) {
                    viewModel.addSearchHistory(submitted)
                }
                val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.hideSoftInputFromWindow(v.windowToken, 0)
                v.clearFocus()
                true
            } else {
                false
            }
        }
        binding.btnSearchClear.setOnClickListener {
            binding.searchEditText.setText("")
        }

        binding.chipSearchAll.setOnClickListener { selectFilter(SearchFilter.ALL) }
        binding.chipSearchTracks.setOnClickListener { selectFilter(SearchFilter.TRACKS) }
        binding.chipSearchVideos.setOnClickListener { selectFilter(SearchFilter.VIDEOS) }
        binding.chipSearchAlbums.setOnClickListener { selectFilter(SearchFilter.ALBUMS) }
        binding.chipSearchArtists.setOnClickListener { selectFilter(SearchFilter.ARTISTS) }
        binding.chipSearchFolders.setOnClickListener { selectFilter(SearchFilter.FOLDERS) }
        binding.chipSearchPlaylists.setOnClickListener { selectFilter(SearchFilter.COLLECTIONS) }

        updateFilterChipVisuals()

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.engineSpec.collect { spec ->
                        val tier = AuroraGlassTier.fromEngineMode(spec.mode)
                        resultsAdapter.allowArtwork = spec.artworkAllowed
                        resultsAdapter.glassTier = tier
                        binding.searchEmptyCard.glassTier = tier
                        binding.btnSearchEmptyAction.glassTier = tier
                        binding.chipSearchAll.glassTier = tier
                        binding.chipSearchTracks.glassTier = tier
                        binding.chipSearchVideos.glassTier = tier
                        binding.chipSearchAlbums.glassTier = tier
                        binding.chipSearchArtists.glassTier = tier
                        binding.chipSearchFolders.glassTier = tier
                        binding.chipSearchPlaylists.glassTier = tier
                    }
                }
                launch {
                    viewModel.prefs.collect {
                        binding.searchEmptyCard.refreshPersonalization()
                        binding.btnSearchEmptyAction.refreshPersonalization()
                        binding.chipSearchAll.refreshPersonalization()
                        binding.chipSearchTracks.refreshPersonalization()
                        binding.chipSearchVideos.refreshPersonalization()
                        binding.chipSearchAlbums.refreshPersonalization()
                        binding.chipSearchArtists.refreshPersonalization()
                        binding.chipSearchFolders.refreshPersonalization()
                        binding.chipSearchPlaylists.refreshPersonalization()
                    }
                }
                launch {
                    viewModel.bottomChromeInsetPx.collect { insetPx ->
                        val minPad = ArtworkBinder.dp(requireContext(), 96)
                        binding.rvSearchResults.setPadding(
                            0,
                            0,
                            0,
                            maxOf(insetPx + ArtworkBinder.dp(requireContext(), 10), minPad)
                        )
                    }
                }
                launch {
                    viewModel.playbackState.collect { pb ->
                        resultsAdapter.currentTrackUri = pb.currentTrack?.contentUri
                    }
                }
                launch {
                    viewModel.favoriteUris.collect { favs ->
                        resultsAdapter.favoriteUris = favs
                    }
                }
                launch { viewModel.searchHistory.collect { renderResults() } }
                launch { viewModel.hasAudioPermission.collect { renderResults() } }
                launch { viewModel.hasVideoPermission.collect { renderResults() } }
                launch { viewModel.allTracks.collect { renderResults() } }
                launch { viewModel.allVideos.collect { renderResults() } }
                launch { viewModel.searchResults.collect { renderResults() } }
            }
        }
    }

    private fun recordCurrentQueryIfActive() {
        val q = viewModel.searchQuery.value.trim()
        if (q.isNotEmpty()) {
            viewModel.addSearchHistory(q)
        }
    }

    private fun selectFilter(filter: SearchFilter) {
        activeFilter = filter
        updateFilterChipVisuals()
        renderResults()
    }

    private fun updateFilterChipVisuals() {
        binding.chipSearchAll.isSelected = activeFilter == SearchFilter.ALL
        binding.chipSearchTracks.isSelected = activeFilter == SearchFilter.TRACKS
        binding.chipSearchVideos.isSelected = activeFilter == SearchFilter.VIDEOS
        binding.chipSearchAlbums.isSelected = activeFilter == SearchFilter.ALBUMS
        binding.chipSearchArtists.isSelected = activeFilter == SearchFilter.ARTISTS
        binding.chipSearchFolders.isSelected = activeFilter == SearchFilter.FOLDERS
        binding.chipSearchPlaylists.isSelected = activeFilter == SearchFilter.COLLECTIONS
    }

    private fun headerLabel(title: String, shown: Int, total: Int): String {
        return if (total > shown) {
            getString(R.string.search_header_capped_format, title, shown, total)
        } else {
            getString(R.string.search_header_count_format, title, total)
        }
    }

    private fun renderResults() {
        if (_binding == null) return
        val results = viewModel.searchResults.value
        val query = viewModel.searchQuery.value.trim()
        val history = viewModel.searchHistory.value
        val capAll = com.example.core.LocalSearchEngine.DEFAULT_ALL_CATEGORY_CAP

        val albumLookup = HashMap<String, com.example.domain.model.AlbumGroup>()
        val items = buildList {
            if ((activeFilter == SearchFilter.ALL || activeFilter == SearchFilter.TRACKS) && results.tracks.isNotEmpty()) {
                val subset = if (activeFilter == SearchFilter.ALL) results.tracks.take(capAll) else results.tracks
                add(SearchUiItem.Header("hdr_tracks", headerLabel("Canciones", subset.size, results.totalTracks)))
                subset.forEach { track ->
                    add(SearchUiItem.TrackItem("trk_${track.contentUri}", track))
                }
            }
            if ((activeFilter == SearchFilter.ALL || activeFilter == SearchFilter.VIDEOS) && results.videos.isNotEmpty()) {
                val subset = if (activeFilter == SearchFilter.ALL) results.videos.take(capAll) else results.videos
                add(SearchUiItem.Header("hdr_videos", headerLabel("Vídeos", subset.size, results.totalVideos)))
                subset.forEach { video ->
                    add(SearchUiItem.VideoRowItem("vid_${video.contentUri}", video))
                }
            }
            if ((activeFilter == SearchFilter.ALL || activeFilter == SearchFilter.ALBUMS) && results.albums.isNotEmpty()) {
                val subset = if (activeFilter == SearchFilter.ALL) results.albums.take(capAll) else results.albums
                add(SearchUiItem.Header("hdr_albums", headerLabel("Álbumes", subset.size, results.totalAlbums)))
                subset.forEach { album ->
                    val gid = "search_album_${album.id}_${album.name}"
                    albumLookup[gid] = album
                    val group = LibraryGroupItem(
                        id = gid,
                        title = album.name,
                        subtitle = "${album.artist} · ${album.tracks.size} canciones",
                        iconRes = R.drawable.ic_album,
                        artworkTrackUri = album.tracks.firstOrNull()?.contentUri,
                        artworkUri = album.artworkUri,
                        tracks = album.tracks
                    )
                    add(SearchUiItem.GroupItem(group.id, group))
                }
            }
            if ((activeFilter == SearchFilter.ALL || activeFilter == SearchFilter.ARTISTS) && results.artists.isNotEmpty()) {
                val subset = if (activeFilter == SearchFilter.ALL) results.artists.take(capAll) else results.artists
                add(SearchUiItem.Header("hdr_artists", headerLabel("Artistas", subset.size, results.totalArtists)))
                subset.forEach { artist ->
                    val group = LibraryGroupItem(
                        id = "search_artist_${artist.name}",
                        title = artist.name,
                        subtitle = "${artist.albumCount} álbumes · ${artist.tracks.size} canciones",
                        iconRes = R.drawable.ic_person,
                        artworkTrackUri = artist.tracks.firstOrNull()?.contentUri,
                        artworkUri = artist.tracks.firstNotNullOfOrNull { it.artworkUri },
                        tracks = artist.tracks
                    )
                    add(SearchUiItem.GroupItem(group.id, group))
                }
            }
            if ((activeFilter == SearchFilter.ALL || activeFilter == SearchFilter.FOLDERS) && results.folders.isNotEmpty()) {
                val subset = if (activeFilter == SearchFilter.ALL) results.folders.take(capAll) else results.folders
                add(
                    SearchUiItem.Header(
                        "hdr_folders",
                        headerLabel(getString(R.string.search_header_folders), subset.size, results.totalFolders)
                    )
                )
                subset.forEach { folder ->
                    val tag = if (folder.isSafTree) "SAF · " else ""
                    val group = LibraryGroupItem(
                        id = "search_folder_${folder.path}",
                        title = folder.name,
                        subtitle = "$tag${folder.tracks.size} canciones",
                        iconRes = R.drawable.ic_folder,
                        tracks = folder.tracks
                    )
                    add(SearchUiItem.GroupItem(group.id, group))
                }
            }
            if ((activeFilter == SearchFilter.ALL || activeFilter == SearchFilter.COLLECTIONS) && results.playlists.isNotEmpty()) {
                val subset = if (activeFilter == SearchFilter.ALL) results.playlists.take(capAll) else results.playlists
                add(SearchUiItem.Header("hdr_playlists", headerLabel("Playlists de música", subset.size, results.totalPlaylists)))
                subset.forEach { playlist ->
                    val group = LibraryGroupItem(
                        id = "search_pl_${playlist.id}",
                        title = playlist.name,
                        subtitle = "${playlist.tracks.size} canciones",
                        iconRes = R.drawable.ic_playlists,
                        artworkTrackUri = playlist.tracks.firstOrNull()?.contentUri,
                        artworkUri = playlist.tracks.firstNotNullOfOrNull { it.artworkUri },
                        tracks = playlist.tracks
                    )
                    add(SearchUiItem.GroupItem(group.id, group))
                }
            }
            if ((activeFilter == SearchFilter.ALL || activeFilter == SearchFilter.COLLECTIONS) && results.videoCollections.isNotEmpty()) {
                val subset = if (activeFilter == SearchFilter.ALL) results.videoCollections.take(capAll) else results.videoCollections
                add(SearchUiItem.Header("hdr_vcols", headerLabel("Colecciones de vídeo", subset.size, results.totalVideoCollections)))
                subset.forEach { col ->
                    add(SearchUiItem.VideoCollectionRowItem("vcol_${col.id}", col))
                }
            }
        }
        searchAlbumsByGroupId = albumLookup

        resultsAdapter.submitList(items)

        val showHistory = query.isEmpty() && history.isNotEmpty()
        historyAdapter.submitList(history)
        binding.searchHistorySection.visibility = if (showHistory) View.VISIBLE else View.GONE

        val navigator = activity as? AuroraHostNavigator
        val hasAudioPerm = viewModel.hasAudioPermission.value
        val hasVideoPerm = viewModel.hasVideoPermission.value
        val tracksCount = viewModel.allTracks.value.size
        val videosCount = viewModel.allVideos.value.size
        val hasAnyMedia = tracksCount > 0 || videosCount > 0

        binding.searchStatusText.text = when {
            query.isEmpty() -> "$tracksCount pistas · $videosCount vídeos"
            items.isEmpty() -> "0 resultados para \"$query\""
            else -> "${results.totalTracks} canciones · ${results.totalVideos} vídeos · ${results.totalFolders} carpetas"
        }

        if (items.isNotEmpty()) {
            binding.searchEmptyCard.visibility = View.GONE
            binding.rvSearchResults.visibility = View.VISIBLE
        } else {
            binding.rvSearchResults.visibility = View.GONE
            if (showHistory && hasAnyMedia) {
                binding.searchEmptyCard.visibility = View.GONE
                return
            }
            binding.searchEmptyCard.visibility = View.VISIBLE
            when {
                !hasAnyMedia && !hasAudioPerm && !hasVideoPerm -> {
                    binding.searchEmptyTitle.text = "Permisos multimedia pendientes"
                    binding.searchEmptyDesc.text =
                        "Concede acceso a tu música o vídeos locales, o añade una carpeta SAF."
                    binding.btnSearchEmptyAction.visibility = View.VISIBLE
                    binding.btnSearchEmptyAction.setText("Conceder permiso")
                    binding.btnSearchEmptyAction.setOnClickListener { navigator?.requestAudioPermission() }
                }
                !hasAnyMedia -> {
                    binding.searchEmptyTitle.text = "Sin contenido multimedia aún"
                    binding.searchEmptyDesc.text =
                        "Añade una carpeta de música o vídeo con SAF para buscar en tu dispositivo."
                    binding.btnSearchEmptyAction.visibility = View.VISIBLE
                    binding.btnSearchEmptyAction.setText("Añadir carpeta SAF")
                    binding.btnSearchEmptyAction.setOnClickListener { navigator?.launchSafFolderPicker() }
                }
                query.isEmpty() -> {
                    binding.searchEmptyTitle.text = "Busca en toda tu biblioteca local"
                    binding.searchEmptyDesc.text = getString(R.string.search_empty_hint)
                    binding.btnSearchEmptyAction.visibility = View.GONE
                }
                else -> {
                    binding.searchEmptyTitle.text = "Sin resultados"
                    binding.searchEmptyDesc.text = getString(R.string.search_no_results_format, query)
                    binding.btnSearchEmptyAction.visibility = View.VISIBLE
                    binding.btnSearchEmptyAction.setText("Limpiar búsqueda")
                    binding.btnSearchEmptyAction.setOnClickListener {
                        binding.searchEditText.setText("")
                        selectFilter(SearchFilter.ALL)
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        debounceJob?.cancel()
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val SEARCH_DEBOUNCE_MS = 220L
    }
}
