package com.example.ui.library

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.activity.OnBackPressedCallback
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.R
import com.example.databinding.FragmentLibraryBinding
import com.example.domain.model.Track
import com.example.presentation.LibrarySortOrder
import com.example.presentation.LibrarySourceFilter
import com.example.presentation.MainViewModel
import com.example.ui.adapter.GroupAdapter
import com.example.ui.adapter.LibraryGroupItem
import com.example.ui.adapter.TrackAdapter
import com.example.ui.common.ArtworkBinder
import com.example.ui.common.AuroraHostNavigator
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.GlassDialog
import kotlinx.coroutines.launch

class LibraryFragment : Fragment() {

    private enum class Tab {
        ALL, SONGS, ALBUMS, ARTISTS, FOLDERS, FAVORITES
    }

    private var _binding: FragmentLibraryBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()

    private lateinit var trackAdapter: TrackAdapter
    private lateinit var groupAdapter: GroupAdapter

    private var currentTab: Tab = Tab.ALL
    private var drillDownTitle: String? = null
    private var drillDownTracks: List<Track> = emptyList()
    private var pendingGroupFilter: String? = null
    private var selectionMode: Boolean = false
    private val selectedUris = linkedSetOf<String>()
    private var currentIsGridLayout: Boolean? = null
    private var lastBottomInsetPx: Int = 0

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (selectionMode) {
                exitSelectionMode()
            } else {
                exitDrillDown()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            currentTab = mapExternalTab(arguments?.getString(ARG_INITIAL_TAB)) ?: Tab.ALL
            pendingGroupFilter = arguments?.getString(ARG_INITIAL_GROUP)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentLibraryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val navigator = activity as? AuroraHostNavigator
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)

        trackAdapter = TrackAdapter(
            artworkCache = viewModel.artworkCache,
            onTrackClick = { _, index ->
                viewModel.playTracks(trackAdapter.currentList, index)
            },
            onToggleFavorite = { track -> viewModel.toggleFavorite(track.contentUri) },
            onPlayNext = { track -> viewModel.addToQueueNext(track) },
            onAddToQueueEnd = { track -> viewModel.addToQueueEnd(track) },
            onGoToAlbum = { track -> openAlbumDrillDown(track.album) },
            onGoToArtist = { track -> openArtistDrillDown(track.artist) },
            onShowTrackInfo = { track ->
                ArtworkBinder.showTrackInfoDialog(requireContext(), track) {
                    viewModel.evictTrackArtwork(track)
                }
            },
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
            onToggleSelect = { track ->
                if (!selectionMode) {
                    selectionMode = true
                    backCallback.isEnabled = true
                }
                if (!selectedUris.add(track.contentUri)) {
                    selectedUris.remove(track.contentUri)
                }
                syncSelectionUi()
            }
        )

        groupAdapter = GroupAdapter(
            artworkCache = viewModel.artworkCache,
            onGroupClick = { group ->
                drillDownTitle = group.title
                drillDownTracks = group.tracks
                backCallback.isEnabled = true
                renderCurrentView()
            },
            onGroupPlay = { group ->
                viewModel.playTracks(group.tracks, 0)
            }
        )

        binding.rvLibrary.layoutManager = LinearLayoutManager(requireContext())

        binding.tabAll.setOnClickListener { selectTab(Tab.ALL) }
        binding.tabSongs.setOnClickListener { selectTab(Tab.SONGS) }
        binding.tabAlbums.setOnClickListener { selectTab(Tab.ALBUMS) }
        binding.tabArtists.setOnClickListener { selectTab(Tab.ARTISTS) }
        binding.tabFolders.setOnClickListener { selectTab(Tab.FOLDERS) }
        binding.tabFavorites.setOnClickListener { selectTab(Tab.FAVORITES) }

        binding.librarySearchInput.setText(viewModel.libraryQuery.value)
        if (viewModel.libraryQuery.value.isNotEmpty()) {
            binding.librarySearchCard.visibility = View.VISIBLE
        }
        binding.librarySearchInput.doAfterTextChanged { text ->
            viewModel.updateLibraryQuery(text?.toString().orEmpty())
        }

        binding.btnLibrarySearch.setOnClickListener {
            val isVisible = binding.librarySearchCard.visibility == View.VISIBLE
            if (isVisible && binding.librarySearchInput.text?.isNotEmpty() == true) {
                binding.librarySearchInput.setText("")
            }
            binding.librarySearchCard.visibility = if (isVisible) View.GONE else View.VISIBLE
        }
        binding.btnLibrarySort.setOnClickListener { showSortDialog() }
        binding.btnLibraryMore.setOnClickListener { anchor ->
            showLibraryOverflowMenu(anchor, navigator)
        }

        binding.btnBatchClear.setOnClickListener { exitSelectionMode() }
        binding.btnBatchPlay.setOnClickListener {
            val chosen = resolveSelectedTracks()
            if (chosen.isNotEmpty()) {
                viewModel.playTracks(chosen, 0)
                exitSelectionMode()
            }
        }
        binding.btnBatchQueue.setOnClickListener {
            val chosen = resolveSelectedTracks()
            if (chosen.isNotEmpty()) {
                viewModel.addTracksToQueueEnd(chosen)
                exitSelectionMode()
            }
        }
        binding.btnBatchFavorite.setOnClickListener {
            if (selectedUris.isNotEmpty()) {
                viewModel.addTracksToFavorites(selectedUris.toList())
                exitSelectionMode()
            }
        }
        binding.btnBatchPlaylist.setOnClickListener {
            val uris = selectedUris.toList()
            if (uris.isEmpty()) return@setOnClickListener
            ArtworkBinder.showAddMultipleToPlaylistSheet(
                context = requireContext(),
                headerLabel = "${uris.size} canciones seleccionadas",
                playlists = viewModel.playlists.value,
                onSelectPlaylist = { id ->
                    viewModel.addTracksToPlaylist(id, uris)
                    exitSelectionMode()
                },
                onCreateNewPlaylist = { name ->
                    viewModel.createPlaylistAndAddTracks(name, uris)
                    exitSelectionMode()
                }
            )
        }

        binding.btnLibraryBack.setOnClickListener { exitDrillDown() }

        binding.btnLibraryPlayAll.setOnClickListener {
            val list = activeTrackList()
            if (list.isNotEmpty()) viewModel.playTracks(list, 0)
        }
        binding.btnLibraryShuffleAll.setOnClickListener {
            val list = activeTrackList()
            if (list.isNotEmpty()) viewModel.playTracks(list.shuffled(), 0)
        }

        updateTabVisuals()
        observeState()
    }

    fun selectExternalTab(tabKey: String, groupFilter: String? = null) {
        val target = mapExternalTab(tabKey) ?: return
        pendingGroupFilter = groupFilter
        if (_binding != null) {
            selectTab(target, preservePendingGroup = groupFilter != null)
        } else {
            currentTab = target
        }
    }

    private fun openAlbumDrillDown(albumName: String) {
        currentTab = Tab.ALBUMS
        pendingGroupFilter = albumName
        updateTabVisuals()
        tryApplyPendingGroupDrillDown()
        renderCurrentView()
    }

    private fun openArtistDrillDown(artistName: String) {
        currentTab = Tab.ARTISTS
        pendingGroupFilter = artistName
        updateTabVisuals()
        tryApplyPendingGroupDrillDown()
        renderCurrentView()
    }

    private fun tryApplyPendingGroupDrillDown(): Boolean {
        val targetName = pendingGroupFilter ?: return false
        when (currentTab) {
            Tab.ALBUMS -> {
                val match = viewModel.albums.value.firstOrNull {
                    it.name.equals(targetName, ignoreCase = true)
                } ?: return false
                pendingGroupFilter = null
                drillDownTitle = match.name
                drillDownTracks = match.tracks
                backCallback.isEnabled = true
                return true
            }
            Tab.ARTISTS -> {
                val match = viewModel.artists.value.firstOrNull {
                    it.name.equals(targetName, ignoreCase = true)
                } ?: return false
                pendingGroupFilter = null
                drillDownTitle = match.name
                drillDownTracks = match.tracks
                backCallback.isEnabled = true
                return true
            }
            else -> {
                pendingGroupFilter = null
                return false
            }
        }
    }

    fun toggleMultiSelectMode() {
        if (selectionMode) {
            exitSelectionMode()
        } else {
            selectionMode = true
            backCallback.isEnabled = true
            syncSelectionUi()
        }
    }

    private fun mapExternalTab(key: String?): Tab? = when (key) {
        ARG_TAB_FOLDERS -> Tab.FOLDERS
        ARG_TAB_FAVORITES -> Tab.FAVORITES
        ARG_TAB_ALBUMS -> Tab.ALBUMS
        ARG_TAB_ARTISTS -> Tab.ARTISTS
        else -> null
    }

    private fun showLibraryOverflowMenu(anchor: View, navigator: AuroraHostNavigator?) {
        PopupMenu(requireContext(), anchor).apply {
            menu.add(
                0,
                1,
                0,
                if (selectionMode) "Salir de selección múltiple" else "Selección múltiple"
            )
            menu.add(0, 2, 1, "Filtrar origen (${viewModel.librarySourceFilter.value.label})")
            menu.add(0, 3, 2, "Añadir carpeta SAF")
            menu.add(0, 4, 3, "Reescanear biblioteca")
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> { toggleMultiSelectMode(); true }
                    2 -> { showSourceFilterDialog(); true }
                    3 -> { navigator?.launchSafFolderPicker(); true }
                    4 -> { viewModel.rescanLibrary(incremental = true); true }
                    else -> false
                }
            }
            show()
        }
    }

    private fun showSourceFilterDialog() {
        val filters = LibrarySourceFilter.entries
        val labels = filters.map { it.label }.toTypedArray()
        val currentIdx = filters.indexOf(viewModel.librarySourceFilter.value).coerceAtLeast(0)
        GlassDialog.builder(requireContext())
            .setTitle("Origen de canciones")
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                viewModel.setLibrarySourceFilter(filters[which])
                dialog.dismiss()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun selectTab(tab: Tab, preservePendingGroup: Boolean = false) {
        if (!preservePendingGroup) {
            pendingGroupFilter = null
        }
        val supportsTrackSelection = tab == Tab.ALL || tab == Tab.SONGS || tab == Tab.FAVORITES
        if (!supportsTrackSelection && selectionMode) {
            selectionMode = false
            selectedUris.clear()
            syncSelectionUi()
        }
        drillDownTitle = null
        drillDownTracks = emptyList()
        currentTab = tab
        if (!selectionMode) backCallback.isEnabled = false
        updateTabVisuals()
        if (preservePendingGroup) {
            tryApplyPendingGroupDrillDown()
        }
        renderCurrentView()
    }

    private fun updateTabVisuals() {
        binding.tabAll.isSelected = currentTab == Tab.ALL
        binding.tabSongs.isSelected = currentTab == Tab.SONGS
        binding.tabAlbums.isSelected = currentTab == Tab.ALBUMS
        binding.tabArtists.isSelected = currentTab == Tab.ARTISTS
        binding.tabFolders.isSelected = currentTab == Tab.FOLDERS
        binding.tabFavorites.isSelected = currentTab == Tab.FAVORITES
    }

    private fun showSortDialog() {
        val orders = LibrarySortOrder.entries
        val labels = orders.map { it.label }.toTypedArray()
        val currentIdx = orders.indexOf(viewModel.librarySortOrder.value).coerceAtLeast(0)
        GlassDialog.builder(requireContext())
            .setTitle("Ordenar biblioteca")
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                viewModel.setLibrarySortOrder(orders[which])
                dialog.dismiss()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun exitSelectionMode() {
        selectionMode = false
        selectedUris.clear()
        backCallback.isEnabled = drillDownTitle != null
        syncSelectionUi()
    }

    private fun syncSelectionUi() {
        if (_binding == null) return
        trackAdapter.selectionMode = selectionMode
        trackAdapter.selectedUris = selectedUris.toSet()
        binding.libraryBatchBar.visibility = if (selectionMode) View.VISIBLE else View.GONE
        binding.batchCountLabel.text = if (selectedUris.size == 1) {
            "1 seleccionada"
        } else {
            "${selectedUris.size} seleccionadas"
        }
    }

    private fun resolveSelectedTracks(): List<Track> {
        val set = selectedUris.toSet()
        return viewModel.allTracks.value.filter { it.contentUri in set }
    }

    private fun exitDrillDown() {
        drillDownTitle = null
        drillDownTracks = emptyList()
        backCallback.isEnabled = selectionMode
        renderCurrentView()
    }

    private fun activeTrackList(): List<Track> {
        if (drillDownTitle != null) {
            return viewModel.applyLibraryTransform(drillDownTracks)
        }
        return when (currentTab) {
            Tab.ALL, Tab.SONGS -> viewModel.filteredLibraryTracks.value
            Tab.FAVORITES -> viewModel.applyLibraryTransform(viewModel.favoriteTracks.value)
            else -> emptyList()
        }
    }

    private fun renderCurrentView() {
        if (_binding == null) return

        tryApplyPendingGroupDrillDown()
        val inDrillDown = drillDownTitle != null
        binding.btnLibraryBack.visibility = if (inDrillDown) View.VISIBLE else View.GONE
        binding.libraryTabsScroll.visibility = if (inDrillDown) View.GONE else View.VISIBLE

        if (inDrillDown) {
            ensureLibraryLayout(useGrid = false)
            val transformed = viewModel.applyLibraryTransform(drillDownTracks)
            binding.libraryTitle.text = drillDownTitle
            binding.libraryCount.text = "${transformed.size} canciones · ${viewModel.librarySortOrder.value.label}"
            binding.libraryActionsBar.visibility =
                if (transformed.isNotEmpty()) View.VISIBLE else View.GONE
            if (binding.rvLibrary.adapter !== trackAdapter) {
                binding.rvLibrary.adapter = trackAdapter
            }
            trackAdapter.submitList(transformed)
            updateEmptyState(isEmpty = transformed.isEmpty())
            return
        }

        binding.libraryTitle.text = "Biblioteca"

        when (currentTab) {
            Tab.ALL, Tab.SONGS, Tab.FAVORITES -> {
                ensureLibraryLayout(useGrid = false)
                val tracks = activeTrackList()
                val sourceSuffix = if (viewModel.librarySourceFilter.value != LibrarySourceFilter.ALL) {
                    " · ${viewModel.librarySourceFilter.value.label}"
                } else {
                    ""
                }
                binding.libraryCount.text =
                    "${tracks.size} canciones · ${viewModel.librarySortOrder.value.label}$sourceSuffix"
                binding.libraryActionsBar.visibility =
                    if (tracks.isNotEmpty()) View.VISIBLE else View.GONE
                if (binding.rvLibrary.adapter !== trackAdapter) {
                    binding.rvLibrary.adapter = trackAdapter
                }
                trackAdapter.submitList(tracks)
                updateEmptyState(isEmpty = tracks.isEmpty())
            }
            Tab.ALBUMS -> {
                val q = viewModel.libraryQuery.value.trim().lowercase()
                val items = viewModel.albums.value
                    .filter { q.isEmpty() || it.name.lowercase().contains(q) || it.artist.lowercase().contains(q) }
                    .map { al ->
                        val first = al.tracks.firstOrNull()
                        LibraryGroupItem(
                            id = "album_${al.id}_${al.name}",
                            title = al.name,
                            subtitle = "${al.artist} · ${al.tracks.size} canciones",
                            iconRes = R.drawable.ic_album,
                            artworkTrackUri = first?.contentUri,
                            artworkUri = al.artworkUri,
                            tracks = al.tracks
                        )
                    }
                showGroupList(items, "${items.size} álbumes", useGrid = true)
            }
            Tab.ARTISTS -> {
                val q = viewModel.libraryQuery.value.trim().lowercase()
                val items = viewModel.artists.value
                    .filter { q.isEmpty() || it.name.lowercase().contains(q) }
                    .map { a ->
                        LibraryGroupItem(
                            id = "artist_${a.name}",
                            title = a.name,
                            subtitle = "${a.albumCount} álbumes · ${a.tracks.size} canciones",
                            iconRes = R.drawable.ic_person,
                            artworkTrackUri = a.tracks.firstOrNull()?.contentUri,
                            artworkUri = a.tracks.firstNotNullOfOrNull { it.artworkUri },
                            tracks = a.tracks
                        )
                    }
                showGroupList(items, "${items.size} artistas", useGrid = false)
            }
            Tab.FOLDERS -> {
                val q = viewModel.libraryQuery.value.trim().lowercase()
                val items = viewModel.folders.value
                    .filter { q.isEmpty() || it.name.lowercase().contains(q) }
                    .map { f ->
                        val tag = if (f.isSafTree) "SAF · " else ""
                        LibraryGroupItem(
                            id = "folder_${f.path}",
                            title = f.name,
                            subtitle = "$tag${f.tracks.size} canciones",
                            iconRes = R.drawable.ic_folder,
                            tracks = f.tracks
                        )
                    }
                showGroupList(items, "${items.size} carpetas", useGrid = false)
            }
        }
    }

    private fun ensureLibraryLayout(useGrid: Boolean) {
        if (_binding == null) return
        if (currentIsGridLayout != useGrid || binding.rvLibrary.layoutManager == null) {
            currentIsGridLayout = useGrid
            binding.rvLibrary.layoutManager = if (useGrid) {
                val spans = if (resources.configuration.screenWidthDp >= 600) 3 else 2
                GridLayoutManager(requireContext(), spans)
            } else {
                LinearLayoutManager(requireContext())
            }
            applyLibraryListPadding()
        }
        groupAdapter.isGridMode = useGrid
    }

    private fun applyLibraryListPadding() {
        if (_binding == null) return
        val horizPad = if (currentIsGridLayout == true) ArtworkBinder.dp(requireContext(), 11) else 0
        val minPad = ArtworkBinder.dp(requireContext(), 96)
        val bottomPad = maxOf(lastBottomInsetPx + ArtworkBinder.dp(requireContext(), 10), minPad)
        binding.rvLibrary.setPadding(horizPad, 0, horizPad, bottomPad)
    }

    private fun showGroupList(items: List<LibraryGroupItem>, countText: String, useGrid: Boolean) {
        ensureLibraryLayout(useGrid = useGrid)
        binding.libraryCount.text = countText
        binding.libraryActionsBar.visibility = View.GONE
        if (binding.rvLibrary.adapter !== groupAdapter) {
            binding.rvLibrary.adapter = groupAdapter
        }
        groupAdapter.submitList(items)
        updateEmptyState(isEmpty = items.isEmpty())
    }

    private fun updateEmptyState(isEmpty: Boolean) {
        if (_binding == null) return
        if (!isEmpty) {
            binding.libraryEmptyCard.visibility = View.GONE
            return
        }
        binding.libraryEmptyCard.visibility = View.VISIBLE
        val navigator = activity as? AuroraHostNavigator
        val hasPerm = viewModel.hasAudioPermission.value
        val hasAnyTracks = viewModel.allTracks.value.isNotEmpty()
        val hasFilterOrQuery = viewModel.libraryQuery.value.isNotBlank() ||
            viewModel.librarySourceFilter.value != LibrarySourceFilter.ALL

        when {
            hasFilterOrQuery -> {
                binding.libraryEmptyText.text = "No hay resultados con los filtros actuales."
                binding.btnLibraryEmptyAction.visibility = View.VISIBLE
                binding.btnLibraryEmptyAction.setText("Limpiar filtros")
                binding.btnLibraryEmptyAction.setOnClickListener {
                    binding.librarySearchInput.setText("")
                    viewModel.updateLibraryQuery("")
                    viewModel.setLibrarySourceFilter(LibrarySourceFilter.ALL)
                }
            }
            currentTab == Tab.FAVORITES -> {
                binding.libraryEmptyText.text =
                    "Aún no tienes canciones favoritas. Toca el corazón en cualquier pista."
                binding.btnLibraryEmptyAction.visibility = if (hasAnyTracks) View.VISIBLE else View.GONE
                binding.btnLibraryEmptyAction.setText("Ver canciones")
                binding.btnLibraryEmptyAction.setOnClickListener { selectTab(Tab.ALL) }
            }
            !hasAnyTracks && !hasPerm -> {
                binding.libraryEmptyText.text =
                    "Aurora necesita permiso de audio para mostrar tu música local o puedes elegir una carpeta SAF."
                binding.btnLibraryEmptyAction.visibility = View.VISIBLE
                binding.btnLibraryEmptyAction.setText("Conceder permiso")
                binding.btnLibraryEmptyAction.setOnClickListener { navigator?.requestAudioPermission() }
            }
            !hasAnyTracks -> {
                binding.libraryEmptyText.text =
                    "Sin pistas detectadas en MediaStore. Selecciona una carpeta con SAF o reescanea."
                binding.btnLibraryEmptyAction.visibility = View.VISIBLE
                binding.btnLibraryEmptyAction.setText("Añadir carpeta SAF")
                binding.btnLibraryEmptyAction.setOnClickListener { navigator?.launchSafFolderPicker() }
            }
            else -> {
                binding.libraryEmptyText.text = "No hay elementos en esta categoría."
                binding.btnLibraryEmptyAction.visibility = View.GONE
            }
        }
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.isScanning.collect { scanning ->
                        binding.libraryScanningBar.visibility =
                            if (scanning) View.VISIBLE else View.GONE
                    }
                }
                launch {
                    viewModel.engineSpec.collect { spec ->
                        val tier = AuroraGlassTier.fromEngineMode(spec.mode)
                        trackAdapter.allowArtwork = spec.artworkAllowed
                        trackAdapter.glassTier = tier
                        groupAdapter.allowArtwork = spec.artworkAllowed
                        groupAdapter.glassTier = tier

                        binding.btnLibraryBack.glassTier = tier
                        binding.btnLibrarySearch.glassTier = tier
                        binding.btnLibrarySort.glassTier = tier
                        binding.btnLibraryMore.glassTier = tier
                        binding.librarySearchCard.glassTier = tier
                        binding.libraryEmptyCard.glassTier = tier
                        binding.btnLibraryEmptyAction.glassTier = tier
                        binding.libraryBatchBar.glassTier = tier
                        binding.btnLibraryPlayAll.glassTier = tier
                        binding.btnLibraryShuffleAll.glassTier = tier
                        binding.tabAll.glassTier = tier
                        binding.tabSongs.glassTier = tier
                        binding.tabAlbums.glassTier = tier
                        binding.tabArtists.glassTier = tier
                        binding.tabFolders.glassTier = tier
                        binding.tabFavorites.glassTier = tier
                    }
                }
                launch {
                    viewModel.prefs.collect {
                        binding.btnLibraryBack.refreshPersonalization()
                        binding.btnLibrarySearch.refreshPersonalization()
                        binding.btnLibrarySort.refreshPersonalization()
                        binding.btnLibraryMore.refreshPersonalization()
                        binding.librarySearchCard.refreshPersonalization()
                        binding.libraryEmptyCard.refreshPersonalization()
                        binding.btnLibraryEmptyAction.refreshPersonalization()
                        binding.libraryBatchBar.refreshPersonalization()
                        binding.btnLibraryPlayAll.refreshPersonalization()
                        binding.btnLibraryShuffleAll.refreshPersonalization()
                        binding.tabAll.refreshPersonalization()
                        binding.tabSongs.refreshPersonalization()
                        binding.tabAlbums.refreshPersonalization()
                        binding.tabArtists.refreshPersonalization()
                        binding.tabFolders.refreshPersonalization()
                        binding.tabFavorites.refreshPersonalization()
                    }
                }
                launch {
                    viewModel.bottomChromeInsetPx.collect { insetPx ->
                        lastBottomInsetPx = insetPx
                        applyLibraryListPadding()
                    }
                }
                launch { viewModel.librarySourceFilter.collect { renderCurrentView() } }
                launch { viewModel.librarySortOrder.collect { renderCurrentView() } }
                launch { viewModel.libraryQuery.collect { renderCurrentView() } }
                launch {
                    viewModel.playbackState.collect { pb ->
                        trackAdapter.currentTrackUri = pb.currentTrack?.contentUri
                    }
                }
                launch {
                    viewModel.favoriteUris.collect { favs ->
                        trackAdapter.favoriteUris = favs
                    }
                }
                launch {
                    viewModel.filteredLibraryTracks.collect {
                        if (drillDownTitle != null || currentTab == Tab.ALL || currentTab == Tab.SONGS) {
                            renderCurrentView()
                        }
                    }
                }
                launch { viewModel.artists.collect { if (currentTab == Tab.ARTISTS) renderCurrentView() } }
                launch { viewModel.albums.collect { if (currentTab == Tab.ALBUMS) renderCurrentView() } }
                launch { viewModel.folders.collect { if (currentTab == Tab.FOLDERS) renderCurrentView() } }
                launch { viewModel.favoriteTracks.collect { if (currentTab == Tab.FAVORITES) renderCurrentView() } }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        currentIsGridLayout = null
        _binding = null
    }

    companion object {
        private const val ARG_INITIAL_TAB = "initial_tab"
        private const val ARG_INITIAL_GROUP = "initial_group"
        const val ARG_TAB_FOLDERS = "folders"
        const val ARG_TAB_FAVORITES = "favorites"
        const val ARG_TAB_ALBUMS = "albums"
        const val ARG_TAB_ARTISTS = "artists"

        fun newInstance(initialTab: String? = null, initialGroup: String? = null): LibraryFragment {
            return LibraryFragment().apply {
                if (initialTab != null || initialGroup != null) {
                    arguments = Bundle().apply {
                        initialTab?.let { putString(ARG_INITIAL_TAB, it) }
                        initialGroup?.let { putString(ARG_INITIAL_GROUP, it) }
                    }
                }
            }
        }
    }
}
