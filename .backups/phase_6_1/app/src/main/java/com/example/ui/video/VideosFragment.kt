package com.example.ui.video

import android.app.Activity
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.R
import com.example.core.FormatUtils
import com.example.databinding.FragmentVideosBinding
import com.example.domain.model.VideoFilterTab
import com.example.domain.model.VideoItem
import com.example.domain.model.VideoSortOrder
import com.example.presentation.MainViewModel
import com.example.ui.adapter.VideoAdapter
import com.example.ui.adapter.VideoFolderAdapter
import com.example.ui.common.ArtworkBinder
import com.example.ui.common.AuroraHostNavigator
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.GlassDialog
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class VideosFragment : Fragment() {

    private var _binding: FragmentVideosBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()

    private lateinit var videoAdapter: VideoAdapter
    private lateinit var folderAdapter: VideoFolderAdapter

    private var drillFolderPath: String? = null
    private var drillFolderName: String? = null
    private var currentIsGridLayout: Boolean? = null
    private var pendingDeleteVideo: VideoItem? = null

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            exitFolderDrillDown()
        }
    }

    private val deleteRequestLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val target = pendingDeleteVideo
        pendingDeleteVideo = null
        if (result.resultCode == Activity.RESULT_OK && target != null) {
            viewModel.onVideoDeletedConfirmed(target.contentUri)
            if (_binding != null) {
                Snackbar.make(binding.root, "Vídeo eliminado", Snackbar.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentVideosBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val navigator = activity as? AuroraHostNavigator
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)

        videoAdapter = VideoAdapter(
            artworkCache = viewModel.artworkCache,
            onVideoClick = { video -> handleVideoOpen(video, navigator) },
            onPlayFromStart = { video ->
                navigator?.openVideoPlayer(video, startFromBeginning = true, queue = videoAdapter.currentList)
            },
            onResume = { video ->
                navigator?.openVideoPlayer(video, startFromBeginning = false, queue = videoAdapter.currentList)
            },
            onToggleFavorite = { video ->
                viewModel.toggleFavoriteVideo(video)
                val msg = if (video.isFavorite) "Quitado de favoritos" else "Añadido a favoritos"
                Snackbar.make(binding.root, msg, Snackbar.LENGTH_SHORT).show()
            },
            onAddToCollection = { video ->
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
            onShowInfo = { video ->
                VideoArtworkBinder.showVideoInfoDialog(requireContext(), video) {
                    viewModel.evictVideoThumbnail(video.contentUri)
                    renderCurrentView()
                }
            },
            onShare = { video ->
                if (!VideoArtworkBinder.shareVideo(requireContext(), video)) {
                    Snackbar.make(binding.root, "No se pudo compartir este vídeo", Snackbar.LENGTH_SHORT).show()
                }
            },
            onOpenFolder = { video ->
                openFolderDrillDown(video.folderPath, video.folderName.ifBlank { "Carpeta" })
            },
            onForgetProgress = { video ->
                viewModel.forgetVideoProgress(video.contentUri)
                Snackbar.make(binding.root, "Progreso borrado", Snackbar.LENGTH_SHORT).show()
            },
            onDelete = { video -> confirmAndDeleteVideo(video) }
        )

        folderAdapter = VideoFolderAdapter(
            onFolderClick = { folder ->
                openFolderDrillDown(folder.path, folder.name)
            },
            onRemoveSafFolder = { folder ->
                val tree = folder.treeUri ?: return@VideoFolderAdapter
                GlassDialog.builder(requireContext())
                    .setTitle("Desvincular carpeta SAF")
                    .setMessage("Se quitará «${folder.name}» de la biblioteca de vídeos (no borra archivos del dispositivo).")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Quitar") { _, _ ->
                        viewModel.removeVideoSafFolder(tree)
                    }
                    .show()
            }
        )

        binding.tabVideoAll.setOnClickListener { selectFilterTab(VideoFilterTab.ALL) }
        binding.tabVideoFolders.setOnClickListener { selectFilterTab(VideoFilterTab.FOLDERS) }
        binding.tabVideoRecent.setOnClickListener { selectFilterTab(VideoFilterTab.RECENT) }
        binding.tabVideoFavorites.setOnClickListener { selectFilterTab(VideoFilterTab.FAVORITES) }
        binding.tabVideoContinue.setOnClickListener { selectFilterTab(VideoFilterTab.CONTINUE) }

        binding.btnVideosBack.setOnClickListener { exitFolderDrillDown() }
        binding.btnVideosDrillPlay.setOnClickListener {
            val folderVideos = activeDrillFolderVideos()
            val first = folderVideos.firstOrNull() ?: return@setOnClickListener
            navigator?.openVideoPlayer(first, startFromBeginning = false, queue = folderVideos)
        }

        binding.videosSearchInput.setText(viewModel.videoQuery.value)
        if (viewModel.videoQuery.value.isNotEmpty()) {
            binding.videosSearchCard.visibility = View.VISIBLE
            binding.btnVideosSearchClear.visibility = View.VISIBLE
        }
        binding.videosSearchInput.doAfterTextChanged { text ->
            val q = text?.toString().orEmpty()
            binding.btnVideosSearchClear.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE
            viewModel.updateVideoQuery(q)
        }
        binding.btnVideosSearchClear.setOnClickListener {
            binding.videosSearchInput.setText("")
            viewModel.updateVideoQuery("")
        }

        binding.btnVideosSearch.setOnClickListener {
            val isVisible = binding.videosSearchCard.visibility == View.VISIBLE
            if (isVisible && binding.videosSearchInput.text?.isNotEmpty() == true) {
                binding.videosSearchInput.setText("")
            }
            binding.videosSearchCard.visibility = if (isVisible) View.GONE else View.VISIBLE
        }

        binding.btnVideosSort.setOnClickListener { showSortDialog() }
        binding.btnVideosViewMode.setOnClickListener { viewModel.toggleVideoViewMode() }
        binding.btnVideosMore.setOnClickListener { anchor -> showOverflowMenu(anchor, navigator) }

        binding.btnVideosSafRegrant.setOnClickListener {
            val revoked = viewModel.revokedVideoSafFolders.value
            when {
                revoked.size <= 1 -> {
                    navigator?.launchVideoSafFolderPicker(revoked.firstOrNull()?.treeUri)
                }
                else -> {
                    val names = revoked.map { it.displayName }.toTypedArray()
                    GlassDialog.builder(requireContext())
                        .setTitle("Recuperar carpeta SAF")
                        .setItems(names) { dialog, which ->
                            navigator?.launchVideoSafFolderPicker(revoked[which].treeUri)
                            dialog.dismiss()
                        }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
            }
        }
        binding.btnVideosSafDismiss.setOnClickListener {
            val revoked = viewModel.revokedVideoSafFolders.value
            revoked.forEach { viewModel.removeVideoSafFolder(it.treeUri) }
        }

        observeState(navigator)
        renderCurrentView(navigator)
    }

    private fun handleVideoOpen(video: VideoItem, navigator: AuroraHostNavigator?) {
        val shouldPrompt = video.hasMeaningfulResume && viewModel.prefs.value.videoResumePrompt
        if (shouldPrompt) {
            GlassDialog.builder(requireContext())
                .setTitle("Continuar reproducción")
                .setMessage(
                    "«${video.title}» se quedó en ${FormatUtils.formatDuration(video.lastPositionMs)}."
                )
                .setPositiveButton("Continuar") { _, _ ->
                    navigator?.openVideoPlayer(video, startFromBeginning = false, queue = videoAdapter.currentList)
                }
                .setNegativeButton("Desde el principio") { _, _ ->
                    navigator?.openVideoPlayer(video, startFromBeginning = true, queue = videoAdapter.currentList)
                }
                .show()
        } else {
            navigator?.openVideoPlayer(video, startFromBeginning = false, queue = videoAdapter.currentList)
        }
    }

    private fun selectFilterTab(tab: VideoFilterTab) {
        drillFolderPath = null
        drillFolderName = null
        backCallback.isEnabled = false
        viewModel.setVideoFilterTab(tab)
    }

    private fun openFolderDrillDown(folderPath: String, folderName: String) {
        drillFolderPath = folderPath
        drillFolderName = folderName
        backCallback.isEnabled = true
        renderCurrentView(activity as? AuroraHostNavigator)
    }

    private fun exitFolderDrillDown() {
        drillFolderPath = null
        drillFolderName = null
        backCallback.isEnabled = false
        renderCurrentView(activity as? AuroraHostNavigator)
    }

    private fun activeDrillFolderVideos(): List<VideoItem> {
        val path = drillFolderPath ?: return emptyList()
        val inFolder = viewModel.allVideos.value.filter { it.folderPath == path }
        return viewModel.applyVideoTransform(
            videos = inFolder,
            filterTab = VideoFilterTab.ALL,
            sortOrder = viewModel.videoSortOrder.value,
            query = viewModel.videoQuery.value
        )
    }

    private fun showSortDialog() {
        val orders = VideoSortOrder.entries
        val labels = orders.map { it.label }.toTypedArray()
        val currentIdx = orders.indexOf(viewModel.videoSortOrder.value).coerceAtLeast(0)
        GlassDialog.builder(requireContext())
            .setTitle("Ordenar vídeos")
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                viewModel.setVideoSortOrder(orders[which])
                dialog.dismiss()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showOverflowMenu(anchor: View, navigator: AuroraHostNavigator?) {
        PopupMenu(requireContext(), anchor).apply {
            menu.add(0, 1, 0, "Añadir carpeta SAF")
            menu.add(0, 2, 1, "Reescanear vídeos")
            menu.add(0, 3, 2, "Colecciones de vídeo")
            menu.add(0, 4, 3, "Ajustes de vídeo")
            if (viewModel.recentVideos.value.isNotEmpty() || viewModel.continueWatchingVideos.value.isNotEmpty()) {
                menu.add(0, 5, 4, "Limpiar historial de vídeo")
            }
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> { navigator?.launchVideoSafFolderPicker(); true }
                    2 -> {
                        viewModel.rescanVideos(incremental = true)
                        Snackbar.make(binding.root, "Escaneando vídeos locales…", Snackbar.LENGTH_SHORT).show()
                        true
                    }
                    3 -> { navigator?.openCollectionsVideosTab(); true }
                    4 -> {
                        navigator?.openSettingsCategoryScreen(
                            com.example.ui.settings.SettingsCategoryFragment.CAT_VIDEO_PLAYER
                        )
                        true
                    }
                    5 -> {
                        GlassDialog.builder(requireContext())
                            .setTitle("Limpiar historial de vídeo")
                            .setMessage("Se borrarán las marcas de «Continuar viendo» y reproducciones recientes, manteniendo tus favoritos.")
                            .setNegativeButton("Cancelar", null)
                            .setPositiveButton("Limpiar") { _, _ ->
                                viewModel.clearVideoHistory()
                                Snackbar.make(binding.root, "Historial de vídeo limpiado", Snackbar.LENGTH_SHORT).show()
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

    private fun confirmAndDeleteVideo(video: VideoItem) {
        if (!video.isSafSource && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                pendingDeleteVideo = video
                val pi = MediaStore.createDeleteRequest(
                    requireContext().contentResolver,
                    listOf(Uri.parse(video.contentUri))
                )
                deleteRequestLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
            }.onFailure {
                pendingDeleteVideo = null
                Snackbar.make(binding.root, "No se pudo solicitar eliminación en MediaStore", Snackbar.LENGTH_SHORT).show()
            }
            return
        }

        GlassDialog.builder(requireContext())
            .setTitle("Eliminar vídeo")
            .setMessage("Se eliminará «${video.title}» del dispositivo. Esta acción no se puede deshacer.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Eliminar") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val ok = viewModel.deleteSafOrLegacyVideo(video)
                    if (_binding != null) {
                        val msg = if (ok) "Vídeo eliminado" else "No se pudo eliminar este vídeo"
                        Snackbar.make(binding.root, msg, Snackbar.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun ensureLayoutManager(useGrid: Boolean) {
        if (currentIsGridLayout == useGrid && binding.rvVideos.layoutManager != null) return
        currentIsGridLayout = useGrid
        binding.rvVideos.layoutManager = if (useGrid) {
            val spans = if (resources.configuration.screenWidthDp >= 600) 3 else 2
            GridLayoutManager(requireContext(), spans)
        } else {
            LinearLayoutManager(requireContext())
        }
    }

    private fun updateTabVisuals(activeTab: VideoFilterTab) {
        binding.tabVideoAll.isSelected = activeTab == VideoFilterTab.ALL
        binding.tabVideoFolders.isSelected = activeTab == VideoFilterTab.FOLDERS
        binding.tabVideoRecent.isSelected = activeTab == VideoFilterTab.RECENT
        binding.tabVideoFavorites.isSelected = activeTab == VideoFilterTab.FAVORITES
        binding.tabVideoContinue.isSelected = activeTab == VideoFilterTab.CONTINUE
    }

    private fun renderCurrentView(navigator: AuroraHostNavigator? = activity as? AuroraHostNavigator) {
        if (_binding == null) return

        val activeTab = viewModel.videoFilterTab.value
        val sortOrder = viewModel.videoSortOrder.value
        val isGridMode = viewModel.videoGridMode.value
        val query = viewModel.videoQuery.value.trim()
        val inDrillDown = drillFolderPath != null

        updateTabVisuals(activeTab)

        binding.btnVideosBack.visibility = if (inDrillDown) View.VISIBLE else View.GONE
        binding.videosTitleIcon.visibility = if (inDrillDown) View.GONE else View.VISIBLE
        binding.videosTabsScroll.visibility = if (inDrillDown) View.GONE else View.VISIBLE

        binding.btnVideosViewMode.setImageResource(
            if (isGridMode) R.drawable.ic_list_view else R.drawable.ic_grid_view
        )
        binding.btnVideosViewMode.contentDescription =
            if (isGridMode) "Cambiar a vista de lista" else "Cambiar a vista de cuadrícula"

        val showingFolders = !inDrillDown && activeTab == VideoFilterTab.FOLDERS
        binding.btnVideosViewMode.visibility = if (showingFolders) View.GONE else View.VISIBLE
        binding.btnVideosSort.visibility = if (showingFolders) View.GONE else View.VISIBLE

        if (showingFolders) {
            binding.videosTitle.text = "Vídeos"
            binding.btnVideosDrillPlay.visibility = View.GONE
            binding.videosModeSummary.visibility = View.VISIBLE
            binding.videosModeSummary.text = "Carpetas locales y SAF"

            val q = query.lowercase()
            val folders = viewModel.videoFolders.value.filter {
                q.isEmpty() || it.name.lowercase().contains(q)
            }
            binding.videosCountSubtitle.text =
                if (folders.size == 1) "1 carpeta" else "${folders.size} carpetas"

            ensureLayoutManager(useGrid = false)
            if (binding.rvVideos.adapter !== folderAdapter) {
                binding.rvVideos.adapter = folderAdapter
            }
            folderAdapter.submitList(folders)
            updateEmptyState(isEmpty = folders.isEmpty(), activeTab = activeTab, navigator = navigator)
            return
        }

        val items = if (inDrillDown) {
            activeDrillFolderVideos()
        } else {
            viewModel.filteredVideos.value
        }

        binding.videosTitle.text = if (inDrillDown) (drillFolderName ?: "Carpeta") else "Vídeos"
        binding.videosCountSubtitle.text =
            if (items.size == 1) "1 vídeo" else "${items.size} vídeos"

        if (inDrillDown && items.isNotEmpty()) {
            binding.btnVideosDrillPlay.visibility = View.VISIBLE
            binding.videosModeSummary.visibility = View.GONE
        } else {
            binding.btnVideosDrillPlay.visibility = View.GONE
            binding.videosModeSummary.visibility = View.VISIBLE
            val viewLabel = if (isGridMode) "Cuadrícula" else "Lista"
            binding.videosModeSummary.text = "$viewLabel · ${sortOrder.label}"
        }

        videoAdapter.isGridMode = isGridMode
        ensureLayoutManager(useGrid = isGridMode)
        if (binding.rvVideos.adapter !== videoAdapter) {
            binding.rvVideos.adapter = videoAdapter
        }
        videoAdapter.submitList(items)
        updateEmptyState(isEmpty = items.isEmpty(), activeTab = activeTab, navigator = navigator)
    }

    private fun updateEmptyState(
        isEmpty: Boolean,
        activeTab: VideoFilterTab,
        navigator: AuroraHostNavigator?
    ) {
        if (!isEmpty) {
            binding.videosEmptyCard.visibility = View.GONE
            return
        }
        binding.videosEmptyCard.visibility = View.VISIBLE
        val hasQuery = viewModel.videoQuery.value.isNotBlank()
        val hasAnyVideos = viewModel.allVideos.value.isNotEmpty()
        val hasPerm = viewModel.hasVideoPermission.value

        when {
            hasQuery -> {
                binding.videosEmptyTitle.text = "Sin coincidencias"
                binding.videosEmptyDesc.text =
                    "No se encontraron vídeos para «${viewModel.videoQuery.value.trim()}»."
                binding.btnVideosGrantPermission.visibility = View.VISIBLE
                binding.btnVideosGrantPermission.setText("Limpiar filtro")
                binding.btnVideosGrantPermission.setOnClickListener {
                    binding.videosSearchInput.setText("")
                    viewModel.updateVideoQuery("")
                }
                binding.btnVideosPickFolder.visibility = View.GONE
            }
            activeTab == VideoFilterTab.FAVORITES -> {
                binding.videosEmptyTitle.text = "Sin vídeos favoritos"
                binding.videosEmptyDesc.text =
                    "Abre el menú de opciones de cualquier vídeo para marcarlo como favorito."
                binding.btnVideosGrantPermission.visibility = if (hasAnyVideos) View.VISIBLE else View.GONE
                binding.btnVideosGrantPermission.setText("Ver todos")
                binding.btnVideosGrantPermission.setOnClickListener { selectFilterTab(VideoFilterTab.ALL) }
                binding.btnVideosPickFolder.visibility = View.GONE
            }
            activeTab == VideoFilterTab.RECENT -> {
                binding.videosEmptyTitle.text = "Sin reproducciones recientes"
                binding.videosEmptyDesc.text =
                    "Los vídeos que reproduzcas aparecerán aquí ordenados por última visualización."
                binding.btnVideosGrantPermission.visibility = if (hasAnyVideos) View.VISIBLE else View.GONE
                binding.btnVideosGrantPermission.setText("Ver todos")
                binding.btnVideosGrantPermission.setOnClickListener { selectFilterTab(VideoFilterTab.ALL) }
                binding.btnVideosPickFolder.visibility = View.GONE
            }
            activeTab == VideoFilterTab.CONTINUE -> {
                binding.videosEmptyTitle.text = "Nada pendiente por continuar"
                binding.videosEmptyDesc.text =
                    "Cuando pauses un vídeo a mitad de reproducción, podrás retomarlo directamente aquí."
                binding.btnVideosGrantPermission.visibility = if (hasAnyVideos) View.VISIBLE else View.GONE
                binding.btnVideosGrantPermission.setText("Ver todos")
                binding.btnVideosGrantPermission.setOnClickListener { selectFilterTab(VideoFilterTab.ALL) }
                binding.btnVideosPickFolder.visibility = View.GONE
            }
            !hasAnyVideos && !hasPerm -> {
                binding.videosEmptyTitle.text = "Biblioteca de vídeo local"
                binding.videosEmptyDesc.text =
                    "Concede permiso de vídeo o selecciona una carpeta SAF para explorar tus vídeos sin conexión."
                binding.btnVideosGrantPermission.visibility = View.VISIBLE
                binding.btnVideosGrantPermission.setText("Conceder permiso")
                binding.btnVideosGrantPermission.setOnClickListener { navigator?.requestVideoPermission() }
                binding.btnVideosPickFolder.visibility = View.VISIBLE
                binding.btnVideosPickFolder.setText("Elegir carpeta")
                binding.btnVideosPickFolder.setOnClickListener { navigator?.launchVideoSafFolderPicker() }
            }
            else -> {
                binding.videosEmptyTitle.text = "Sin vídeos locales"
                binding.videosEmptyDesc.text =
                    "No se detectaron archivos MP4, MKV, WEBM ni otros formatos compatibles. Añade una carpeta SAF o reescanea."
                binding.btnVideosGrantPermission.visibility = View.VISIBLE
                binding.btnVideosGrantPermission.setText("Reescanear")
                binding.btnVideosGrantPermission.setOnClickListener {
                    viewModel.rescanVideos(incremental = false)
                }
                binding.btnVideosPickFolder.visibility = View.VISIBLE
                binding.btnVideosPickFolder.setText("Carpeta SAF")
                binding.btnVideosPickFolder.setOnClickListener { navigator?.launchVideoSafFolderPicker() }
            }
        }
    }

    private fun observeState(navigator: AuroraHostNavigator?) {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.isScanningVideos.collect { scanning ->
                        binding.videosScanningBar.visibility =
                            if (scanning) View.VISIBLE else View.GONE
                    }
                }
                launch {
                    viewModel.revokedVideoSafFolders.collect { revoked ->
                        if (revoked.isEmpty()) {
                            binding.videosSafWarningCard.visibility = View.GONE
                        } else {
                            binding.videosSafWarningCard.visibility = View.VISIBLE
                            val names = revoked.joinToString(", ") { it.displayName }
                            binding.videosSafWarningTitle.text = if (revoked.size == 1) {
                                "Permiso SAF perdido: ${revoked.first().displayName}"
                            } else {
                                "Permiso SAF perdido en ${revoked.size} carpetas"
                            }
                            binding.videosSafWarningDesc.text =
                                "Android ya no mantiene acceso persistente a $names. Vuelve a elegir la carpeta para recuperar los vídeos o desvincúlala."
                        }
                    }
                }
                launch {
                    viewModel.engineSpec.collect { spec ->
                        val tier = AuroraGlassTier.fromEngineMode(spec.mode)
                        videoAdapter.allowArtwork = spec.artworkAllowed
                        videoAdapter.glassTier = tier
                        folderAdapter.glassTier = tier

                        binding.btnVideosBack.glassTier = tier
                        binding.btnVideosSearch.glassTier = tier
                        binding.btnVideosSort.glassTier = tier
                        binding.btnVideosViewMode.glassTier = tier
                        binding.btnVideosMore.glassTier = tier
                        binding.btnVideosDrillPlay.glassTier = tier
                        binding.videosSearchCard.glassTier = tier
                        binding.videosEmptyCard.glassTier = tier
                        binding.btnVideosGrantPermission.glassTier = tier
                        binding.btnVideosPickFolder.glassTier = tier
                        binding.videosSafWarningCard.glassTier = tier
                        binding.btnVideosSafRegrant.glassTier = tier
                        binding.btnVideosSafDismiss.glassTier = tier
                        binding.tabVideoAll.glassTier = tier
                        binding.tabVideoFolders.glassTier = tier
                        binding.tabVideoRecent.glassTier = tier
                        binding.tabVideoFavorites.glassTier = tier
                        binding.tabVideoContinue.glassTier = tier
                    }
                }
                launch {
                    viewModel.prefs.collect {
                        binding.btnVideosBack.refreshPersonalization()
                        binding.btnVideosSearch.refreshPersonalization()
                        binding.btnVideosSort.refreshPersonalization()
                        binding.btnVideosViewMode.refreshPersonalization()
                        binding.btnVideosMore.refreshPersonalization()
                        binding.btnVideosDrillPlay.refreshPersonalization()
                        binding.videosSearchCard.refreshPersonalization()
                        binding.videosEmptyCard.refreshPersonalization()
                        binding.btnVideosGrantPermission.refreshPersonalization()
                        binding.btnVideosPickFolder.refreshPersonalization()
                        binding.videosSafWarningCard.refreshPersonalization()
                        binding.btnVideosSafRegrant.refreshPersonalization()
                        binding.btnVideosSafDismiss.refreshPersonalization()
                        binding.tabVideoAll.refreshPersonalization()
                        binding.tabVideoFolders.refreshPersonalization()
                        binding.tabVideoRecent.refreshPersonalization()
                        binding.tabVideoFavorites.refreshPersonalization()
                        binding.tabVideoContinue.refreshPersonalization()
                    }
                }
                launch {
                    viewModel.bottomChromeInsetPx.collect { insetPx ->
                        val minPad = ArtworkBinder.dp(requireContext(), 96)
                        binding.rvVideos.setPadding(
                            ArtworkBinder.dp(requireContext(), 9),
                            0,
                            ArtworkBinder.dp(requireContext(), 9),
                            maxOf(insetPx + ArtworkBinder.dp(requireContext(), 10), minPad)
                        )
                    }
                }
                launch {
                    combine(
                        combine(
                            viewModel.videoFilterTab,
                            viewModel.videoSortOrder,
                            viewModel.videoQuery,
                            viewModel.videoGridMode
                        ) { tab, sort, query, isGrid ->
                            listOf(tab, sort, query, isGrid)
                        },
                        combine(
                            viewModel.filteredVideos,
                            viewModel.videoFolders,
                            viewModel.hasVideoPermission
                        ) { filtered, folders, hasPerm ->
                            Triple(filtered, folders, hasPerm)
                        }
                    ) { uiTuple, dataTuple ->
                        uiTuple to dataTuple
                    }
                        .distinctUntilChanged()
                        .collect {
                            renderCurrentView(navigator)
                        }
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        currentIsGridLayout = null
        _binding = null
    }
}
