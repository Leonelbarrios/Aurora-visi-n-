package com.example.ui.home

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.R
import com.example.core.FormatUtils
import com.example.databinding.FragmentHomeBinding
import com.example.domain.model.Playlist
import com.example.domain.model.Track
import com.example.domain.model.VideoCollection
import com.example.domain.model.VideoItem
import com.example.gaming.AuroraEngineMode
import com.example.presentation.MainViewModel
import com.example.ui.adapter.GroupAdapter
import com.example.ui.adapter.HomeGroupCardAdapter
import com.example.ui.adapter.HomeVideoCardAdapter
import com.example.ui.adapter.LibraryGroupItem
import com.example.ui.adapter.RecentCardAdapter
import com.example.ui.common.ArtworkBinder
import com.example.ui.common.AuroraHostNavigator
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.video.VideoArtworkBinder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import kotlin.math.abs

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()

    private lateinit var recentAdapter: RecentCardAdapter
    private lateinit var recentVideosAdapter: HomeVideoCardAdapter
    private lateinit var albumsAdapter: HomeGroupCardAdapter
    private lateinit var artistsAdapter: HomeGroupCardAdapter
    private lateinit var homePlaylistsAdapter: GroupAdapter
    private lateinit var homeVideoCollectionsAdapter: GroupAdapter

    private var currentContinueTrack: Track? = null
    private var currentContinueVideo: VideoItem? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val navigator = activity as? AuroraHostNavigator
        binding.homeHeroTitle.text = FormatUtils.getGreeting()

        recentAdapter = RecentCardAdapter(
            artworkCache = viewModel.artworkCache,
            onTrackClick = { _, index ->
                val list = viewModel.recentlyPlayed.value
                if (list.isNotEmpty()) viewModel.playTracks(list, index)
            }
        )
        binding.rvRecentlyPlayed.apply {
            layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
            adapter = recentAdapter
        }

        recentVideosAdapter = HomeVideoCardAdapter(
            artworkCache = viewModel.artworkCache,
            onVideoClick = { video, _ ->
                val queue = recentVideosAdapter.currentList
                navigator?.openVideoPlayer(video, startFromBeginning = false, queue = queue)
            }
        )
        binding.rvHomeRecentVideos.apply {
            layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
            adapter = recentVideosAdapter
        }

        albumsAdapter = HomeGroupCardAdapter(
            artworkCache = viewModel.artworkCache,
            onGroupClick = { item ->
                if (item.tracks.isNotEmpty()) viewModel.playTracks(item.tracks, 0)
            }
        )
        binding.rvHomeAlbums.apply {
            layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
            adapter = albumsAdapter
        }

        artistsAdapter = HomeGroupCardAdapter(
            artworkCache = viewModel.artworkCache,
            onGroupClick = { item ->
                if (item.tracks.isNotEmpty()) viewModel.playTracks(item.tracks, 0)
            }
        )
        binding.rvHomeArtists.apply {
            layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
            adapter = artistsAdapter
        }

        homePlaylistsAdapter = GroupAdapter(
            artworkCache = viewModel.artworkCache,
            onGroupClick = { item ->
                val id = item.id.removePrefix("home_pl_").toLongOrNull() ?: return@GroupAdapter
                navigator?.openPlaylistDetailScreen(id)
            },
            onGroupPlay = { item ->
                if (item.tracks.isNotEmpty()) viewModel.playTracks(item.tracks, 0)
            }
        )
        binding.rvHomePlaylists.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = homePlaylistsAdapter
        }

        homeVideoCollectionsAdapter = GroupAdapter(
            artworkCache = viewModel.artworkCache,
            onGroupClick = { item ->
                val id = item.id.removePrefix("home_vcol_").toLongOrNull() ?: return@GroupAdapter
                navigator?.openVideoCollectionDetailScreen(id)
            },
            onGroupPlay = { item ->
                val id = item.id.removePrefix("home_vcol_").toLongOrNull() ?: return@GroupAdapter
                val col = viewModel.videoCollections.value.firstOrNull { it.id == id } ?: return@GroupAdapter
                val first = col.videos.firstOrNull() ?: return@GroupAdapter
                navigator?.openVideoPlayer(first, startFromBeginning = false, queue = col.videos)
            }
        )
        binding.rvHomeVideoCollections.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = homeVideoCollectionsAdapter
        }

        // A. Header actions & swipe down for Control Center
        binding.btnHomeControlCenter.setOnClickListener { navigator?.openControlCenter() }
        binding.btnHomeSettings.setOnClickListener { navigator?.openSettingsScreen() }
        binding.homeGamingBadge.setOnClickListener { viewModel.toggleQuickGamingMode() }

        val headerSwipe = GestureDetector(
            requireContext(),
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true
                override fun onFling(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    velocityX: Float,
                    velocityY: Float
                ): Boolean {
                    val start = e1 ?: return false
                    val dx = e2.x - start.x
                    val dy = e2.y - start.y
                    if (dy > 90f && abs(dy) > abs(dx)) {
                        navigator?.openControlCenter()
                        return true
                    }
                    return false
                }
            }
        )
        binding.homeHeader.setOnTouchListener { _, event -> headerSwipe.onTouchEvent(event) }

        // B2. Dual Experience Entry Cards
        binding.btnHomeOpenMusic.setOnClickListener { navigator?.openLibraryScreen() }
        binding.btnHomeOpenVideos.setOnClickListener { navigator?.openVideosScreen() }

        // C. Quick Search & Personalization Studio
        binding.btnHomeSearchQuick.setOnClickListener { navigator?.openSearchScreen() }
        binding.btnHomePersonalize.setOnClickListener { navigator?.openPersonalizationScreen() }

        // Empty State actions
        binding.btnGrantAudio.setOnClickListener { navigator?.requestAudioPermission() }
        binding.btnPickSafHome.setOnClickListener { navigator?.launchSafFolderPicker() }

        // D. Continuar escuchando (Música)
        binding.homeContinueCard.setOnClickListener {
            val pb = viewModel.playbackState.value
            val track = currentContinueTrack
            if (track != null && pb.currentTrack?.contentUri != track.contentUri) {
                viewModel.playTracks(listOf(track), 0)
            } else if (pb.currentTrack != null) {
                navigator?.openNowPlayingScreen()
            } else if (track != null) {
                viewModel.playTracks(listOf(track), 0)
            }
        }
        binding.btnContinuePlay.setOnClickListener {
            val pb = viewModel.playbackState.value
            val track = currentContinueTrack ?: return@setOnClickListener
            if (pb.currentTrack?.contentUri == track.contentUri) {
                viewModel.togglePlayPause()
            } else {
                viewModel.playTracks(listOf(track), 0)
            }
        }
        binding.btnContinueMore.setOnClickListener { anchor ->
            val track = currentContinueTrack ?: return@setOnClickListener
            val isFav = track.contentUri in viewModel.favoriteUris.value
            ArtworkBinder.showTrackPopupMenu(
                anchor = anchor,
                isFavorite = isFav,
                onPlayNow = { viewModel.playTracks(listOf(track), 0) },
                onPlayNext = { viewModel.addToQueueNext(track) },
                onAddToQueueEnd = { viewModel.addToQueueEnd(track) },
                onToggleFavorite = { viewModel.toggleFavorite(track.contentUri) },
                onAddToPlaylist = {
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
                onGoToAlbum = { navigator?.openLibraryAlbumGroup(track.album) },
                onGoToArtist = { navigator?.openLibraryArtistGroup(track.artist) },
                onShowInfo = {
                    ArtworkBinder.showTrackInfoDialog(requireContext(), track) {
                        viewModel.evictTrackArtwork(track)
                    }
                }
            )
        }

        // D2. Continuar viendo (Vídeo)
        val resumeVideo = {
            val video = currentContinueVideo
            if (video != null) {
                navigator?.openVideoPlayer(
                    video = video,
                    startFromBeginning = false,
                    queue = viewModel.continueWatchingVideos.value
                )
            }
        }
        binding.homeContinueVideoCard.setOnClickListener { resumeVideo() }
        binding.btnHomeVideoResume.setOnClickListener { resumeVideo() }
        binding.btnHomeVideoMore.setOnClickListener { anchor ->
            val video = currentContinueVideo ?: return@setOnClickListener
            VideoArtworkBinder.showVideoPopupMenu(
                anchor = anchor,
                video = video,
                onPlayFromStart = {
                    navigator?.openVideoPlayer(
                        video = video,
                        startFromBeginning = true,
                        queue = viewModel.continueWatchingVideos.value
                    )
                },
                onResume = { resumeVideo() },
                onToggleFavorite = { viewModel.toggleFavoriteVideo(video) },
                onAddToCollection = {
                    VideoArtworkBinder.showAddToCollectionSheet(
                        context = requireContext(),
                        video = video,
                        collections = viewModel.videoCollections.value,
                        onSelectCollection = { id ->
                            viewModel.addVideoToCollection(id, video.contentUri)
                            Snackbar.make(binding.root, "Añadido a la colección", Snackbar.LENGTH_SHORT).show()
                        },
                        onCreateNewCollection = { name ->
                            viewModel.createVideoCollectionAndAddVideo(name, video.contentUri)
                        }
                    )
                },
                onShowInfo = {
                    VideoArtworkBinder.showVideoInfoDialog(requireContext(), video) {
                        viewModel.evictVideoThumbnail(video.contentUri)
                    }
                },
                onShare = { VideoArtworkBinder.shareVideo(requireContext(), video) },
                onForgetProgress = {
                    viewModel.forgetVideoProgress(video.contentUri)
                    Snackbar.make(binding.root, "Progreso limpiado", Snackbar.LENGTH_SHORT).show()
                },
                onDelete = { navigator?.openVideosScreen() }
            )
        }

        // E. Quick Access Row
        binding.btnHomeFavorites.setOnClickListener {
            if (viewModel.allTracks.value.isEmpty() && viewModel.allVideos.value.isNotEmpty()) {
                navigator?.openVideosScreen()
            } else {
                navigator?.openLibraryFavorites()
            }
        }
        binding.btnHomeFolders.setOnClickListener {
            if (viewModel.allTracks.value.isEmpty() && viewModel.allVideos.value.isNotEmpty()) {
                navigator?.openVideosScreen()
            } else {
                navigator?.openLibraryFolders()
            }
        }

        // Section "Ver todo" actions
        binding.sectionRecentVideosHeader.setAction("Ver todo") { navigator?.openVideosScreen() }
        binding.sectionAlbumsHeader.setAction("Ver todo") { navigator?.openLibraryAlbums() }
        binding.sectionArtistsHeader.setAction("Ver todo") { navigator?.openLibraryArtists() }
        binding.sectionPlaylistsHeader.setAction("Ver todo") { navigator?.openPlaylistsScreen() }
        binding.sectionVideoCollectionsHeader.setAction("Ver todo") { navigator?.openCollectionsVideosTab() }

        observeState()
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.engineSpec.collect { spec ->
                        val tier = AuroraGlassTier.fromEngineMode(spec.mode)
                        binding.btnHomeControlCenter.glassTier = tier
                        binding.btnHomeSettings.glassTier = tier
                        binding.homeGamingBadge.glassTier = tier
                        binding.homeGamingBadge.isSelected = spec.mode != AuroraEngineMode.PREMIUM_MODE
                        binding.homeGamingBadge.setLabel(
                            when (spec.mode) {
                                AuroraEngineMode.PREMIUM_MODE -> "Premium"
                                AuroraEngineMode.GAMING_BALANCED -> "Equilibrado"
                                AuroraEngineMode.GAMING_EXTREME -> "Gaming Extremo"
                            }
                        )

                        binding.btnHomeOpenMusic.glassTier = tier
                        binding.btnHomeOpenVideos.glassTier = tier
                        binding.btnHomeSearchQuick.glassTier = tier
                        binding.btnHomePersonalize.glassTier = tier
                        binding.homePermissionCard.glassTier = tier
                        binding.homeContinueCard.glassTier = tier
                        binding.homeContinueVideoCard.glassTier = tier
                        binding.btnHomeFavorites.glassTier = tier
                        binding.btnHomeFolders.glassTier = tier

                        recentAdapter.allowArtwork = spec.artworkAllowed
                        recentAdapter.glassTier = tier
                        recentVideosAdapter.allowArtwork = spec.artworkAllowed
                        recentVideosAdapter.glassTier = tier
                        albumsAdapter.allowArtwork = spec.artworkAllowed
                        albumsAdapter.glassTier = tier
                        artistsAdapter.allowArtwork = spec.artworkAllowed
                        artistsAdapter.glassTier = tier
                        homePlaylistsAdapter.allowArtwork = spec.artworkAllowed
                        homePlaylistsAdapter.glassTier = tier
                        homeVideoCollectionsAdapter.allowArtwork = spec.artworkAllowed
                        homeVideoCollectionsAdapter.glassTier = tier

                        updateContinueCard()
                        updateContinueVideoCard()
                    }
                }

                launch {
                    viewModel.prefs.collect { prefs ->
                        binding.homePersonalizeSubtitle.text =
                            "${prefs.accentStyle.label} · ${prefs.backdropStyle.label} · ${prefs.artworkStyle.label}"
                        binding.homeGamingBadge.refreshPersonalization()
                        binding.btnHomeOpenMusic.refreshPersonalization()
                        binding.btnHomeOpenVideos.refreshPersonalization()
                        binding.btnHomeSearchQuick.refreshPersonalization()
                        binding.btnHomePersonalize.refreshPersonalization()
                        binding.homePermissionCard.refreshPersonalization()
                        binding.homeContinueCard.refreshPersonalization()
                        binding.homeContinueVideoCard.refreshPersonalization()
                        binding.btnHomeFavorites.refreshPersonalization()
                        binding.btnHomeFolders.refreshPersonalization()
                    }
                }

                launch {
                    viewModel.allTracks.collect {
                        updateLibraryVisibility()
                        updateContinueCard()
                    }
                }

                launch {
                    viewModel.allVideos.collect { allVids ->
                        updateLibraryVisibility()
                        updateContinueVideoCard()
                        updateRecentVideosSection(viewModel.recentVideos.value, allVids)
                    }
                }

                launch {
                    viewModel.recentVideos.collect { recentVids ->
                        updateRecentVideosSection(recentVids, viewModel.allVideos.value)
                    }
                }

                launch {
                    viewModel.continueWatchingVideos.collect {
                        updateContinueVideoCard()
                    }
                }

                launch {
                    viewModel.hasAudioPermission.collect {
                        updateLibraryVisibility()
                    }
                }

                launch {
                    viewModel.hasVideoPermission.collect {
                        updateLibraryVisibility()
                    }
                }

                launch {
                    viewModel.recentlyPlayed.collect { recent ->
                        recentAdapter.submitList(recent)
                        val vis = if (recent.isNotEmpty() && viewModel.allTracks.value.isNotEmpty()) {
                            View.VISIBLE
                        } else {
                            View.GONE
                        }
                        binding.sectionRecentHeader.visibility = vis
                        binding.rvRecentlyPlayed.visibility = vis
                        updateContinueCard()
                    }
                }

                launch {
                    viewModel.albums.collect { albumList ->
                        val items = albumList.take(10).map { al ->
                            LibraryGroupItem(
                                id = "home_album_${al.id}_${al.name}",
                                title = al.name,
                                subtitle = "${al.artist} · ${al.tracks.size}",
                                iconRes = R.drawable.ic_album,
                                artworkTrackUri = al.tracks.firstOrNull()?.contentUri,
                                artworkUri = al.artworkUri,
                                tracks = al.tracks
                            )
                        }
                        albumsAdapter.submitList(items)
                        val vis = if (items.isNotEmpty()) View.VISIBLE else View.GONE
                        binding.sectionAlbumsHeader.visibility = vis
                        binding.rvHomeAlbums.visibility = vis
                    }
                }

                launch {
                    viewModel.artists.collect { artistList ->
                        val items = artistList.take(10).map { ar ->
                            LibraryGroupItem(
                                id = "home_artist_${ar.name}",
                                title = ar.name,
                                subtitle = "${ar.tracks.size} canciones",
                                iconRes = R.drawable.ic_person,
                                artworkTrackUri = ar.tracks.firstOrNull()?.contentUri,
                                artworkUri = ar.tracks.firstNotNullOfOrNull { it.artworkUri },
                                tracks = ar.tracks
                            )
                        }
                        artistsAdapter.submitList(items)
                        val vis = if (items.isNotEmpty()) View.VISIBLE else View.GONE
                        binding.sectionArtistsHeader.visibility = vis
                        binding.rvHomeArtists.visibility = vis
                    }
                }

                launch {
                    viewModel.playlists.collect { list: List<Playlist> ->
                        val items = list.take(4).map { pl ->
                            LibraryGroupItem(
                                id = "home_pl_${pl.id}",
                                title = pl.name,
                                subtitle = if (pl.tracks.size == 1) "1 canción" else "${pl.tracks.size} canciones",
                                iconRes = R.drawable.ic_playlists,
                                artworkTrackUri = pl.tracks.firstOrNull()?.contentUri,
                                artworkUri = pl.tracks.firstNotNullOfOrNull { it.artworkUri },
                                tracks = pl.tracks
                            )
                        }
                        homePlaylistsAdapter.submitList(items)
                        val vis = if (items.isNotEmpty() && viewModel.allTracks.value.isNotEmpty()) {
                            View.VISIBLE
                        } else {
                            View.GONE
                        }
                        binding.sectionPlaylistsHeader.visibility = vis
                        binding.rvHomePlaylists.visibility = vis
                    }
                }

                launch {
                    viewModel.videoCollections.collect { cols: List<VideoCollection> ->
                        val items = cols.take(4).map { col ->
                            LibraryGroupItem(
                                id = "home_vcol_${col.id}",
                                title = col.name,
                                subtitle = if (col.videos.size == 1) "1 vídeo" else "${col.videos.size} vídeos",
                                iconRes = R.drawable.ic_video,
                                artworkTrackUri = null,
                                artworkUri = null,
                                videoUri = col.videos.firstOrNull()?.contentUri,
                                tracks = emptyList()
                            )
                        }
                        homeVideoCollectionsAdapter.submitList(items)
                        val vis = if (items.isNotEmpty()) View.VISIBLE else View.GONE
                        binding.sectionVideoCollectionsHeader.visibility = vis
                        binding.rvHomeVideoCollections.visibility = vis
                    }
                }

                launch {
                    viewModel.favoriteTracks.collect { favs ->
                        val count = favs.size + viewModel.favoriteVideoUris.value.size
                        binding.homeFavoritesCount.text =
                            if (count == 1) "1 elemento" else "$count elementos"
                    }
                }

                launch {
                    viewModel.favoriteVideoUris.collect { favVids ->
                        val count = viewModel.favoriteTracks.value.size + favVids.size
                        binding.homeFavoritesCount.text =
                            if (count == 1) "1 elemento" else "$count elementos"
                    }
                }

                launch {
                    viewModel.folders.collect { folderList ->
                        val total = folderList.size + viewModel.videoFolders.value.size
                        binding.homeFoldersCount.text =
                            if (total == 0) "Acceso SAF"
                            else if (total == 1) "1 carpeta"
                            else "$total carpetas"
                    }
                }

                launch {
                    viewModel.videoFolders.collect { vFolders ->
                        val total = viewModel.folders.value.size + vFolders.size
                        binding.homeFoldersCount.text =
                            if (total == 0) "Acceso SAF"
                            else if (total == 1) "1 carpeta"
                            else "$total carpetas"
                    }
                }

                launch {
                    viewModel.playbackState.collect {
                        updateContinueCard()
                    }
                }

                launch {
                    viewModel.bottomChromeInsetPx.collect { insetPx ->
                        val minPad = ArtworkBinder.dp(requireContext(), 96)
                        binding.homeScroll.setPadding(
                            0,
                            0,
                            0,
                            maxOf(insetPx + ArtworkBinder.dp(requireContext(), 12), minPad)
                        )
                    }
                }
            }
        }
    }

    private fun updateLibraryVisibility() {
        if (_binding == null) return
        val allTracks = viewModel.allTracks.value
        val allVideos = viewModel.allVideos.value
        val hasTracks = allTracks.isNotEmpty()
        val hasVideos = allVideos.isNotEmpty()
        val hasAnyMedia = hasTracks || hasVideos
        val hasAudioPerm = viewModel.hasAudioPermission.value

        binding.homeMusicCount.text = if (allTracks.size == 1) "1 pista" else "${allTracks.size} pistas"
        binding.homeVideosCount.text = if (allVideos.size == 1) "1 vídeo" else "${allVideos.size} vídeos"

        binding.homeLibrarySubtitle.text = when {
            hasAnyMedia -> "${allTracks.size} pistas · ${allVideos.size} vídeos locales"
            hasAudioPerm -> "Sin archivos locales detectados todavía"
            else -> getString(R.string.app_tagline)
        }

        if (!hasAnyMedia) {
            binding.homePermissionCard.visibility = View.VISIBLE
            binding.btnGrantAudio.visibility = if (hasAudioPerm) View.GONE else View.VISIBLE
            binding.homeEmptyTitle.text = if (hasAudioPerm) {
                "Biblioteca vacía"
            } else {
                getString(R.string.permission_audio_title)
            }
            binding.homeEmptyDesc.text = if (hasAudioPerm) {
                "No se encontraron archivos locales aún. Añade una carpeta con SAF para empezar."
            } else {
                getString(R.string.permission_audio_desc)
            }
            binding.homeQuickAccessRow.visibility = View.GONE
            binding.homeContinueCard.visibility = View.GONE
            binding.sectionRecentHeader.visibility = View.GONE
            binding.rvRecentlyPlayed.visibility = View.GONE
            binding.sectionAlbumsHeader.visibility = View.GONE
            binding.rvHomeAlbums.visibility = View.GONE
            binding.sectionArtistsHeader.visibility = View.GONE
            binding.rvHomeArtists.visibility = View.GONE
            binding.sectionPlaylistsHeader.visibility = View.GONE
            binding.rvHomePlaylists.visibility = View.GONE
        } else {
            binding.homePermissionCard.visibility = View.GONE
            binding.homeQuickAccessRow.visibility = View.VISIBLE
        }
    }

    private fun updateContinueCard() {
        if (_binding == null) return
        val all = viewModel.allTracks.value
        if (all.isEmpty()) {
            currentContinueTrack = null
            binding.homeContinueCard.visibility = View.GONE
            return
        }

        val pb = viewModel.playbackState.value
        val activeUri = pb.currentTrack?.contentUri
        val candidate = if (activeUri != null) {
            viewModel.recentlyPlayed.value.firstOrNull { it.contentUri != activeUri }
                ?: all.firstOrNull { it.contentUri != activeUri }
                ?: pb.currentTrack
        } else {
            viewModel.recentlyPlayed.value.firstOrNull() ?: all.firstOrNull()
        }
        currentContinueTrack = candidate

        if (candidate == null) {
            binding.homeContinueCard.visibility = View.GONE
            return
        }

        binding.homeContinueCard.visibility = View.VISIBLE
        binding.homeContinueBadge.text = when {
            activeUri != null && candidate.contentUri != activeUri -> "SUGERENCIA"
            activeUri != null -> "SONANDO AHORA"
            else -> "CONTINUAR ESCUCHANDO"
        }
        binding.homeContinueTitle.text = candidate.title
        binding.homeContinueArtist.text = "${candidate.artist} · ${candidate.album}"

        val isPlayingThis = pb.isPlaying && activeUri == candidate.contentUri
        binding.btnContinuePlay.setImageResource(
            if (isPlayingThis) R.drawable.ic_pause else R.drawable.ic_play
        )

        binding.homeContinueArtwork.bindSingle(
            trackUri = candidate.contentUri,
            artworkUri = candidate.artworkUri,
            artworkCache = viewModel.artworkCache,
            allowArtwork = viewModel.engineSpec.value.artworkAllowed,
            targetPx = 200
        )
    }

    private fun updateContinueVideoCard() {
        if (_binding == null) return
        val candidate = viewModel.continueWatchingVideos.value.firstOrNull()
        currentContinueVideo = candidate
        if (candidate == null) {
            binding.homeContinueVideoCard.visibility = View.GONE
            return
        }

        binding.homeContinueVideoCard.visibility = View.VISIBLE
        binding.homeContinueVideoTitle.text = candidate.title
        val dur = if (candidate.durationMs > 0L) FormatUtils.formatDuration(candidate.durationMs) else ""
        val pos = FormatUtils.formatDuration(candidate.lastPositionMs)
        binding.homeContinueVideoMeta.text =
            if (dur.isNotBlank()) "Quedó en $pos de $dur" else "Quedó en $pos"

        if (candidate.durationMs > 0L) {
            binding.homeContinueVideoProgress.visibility = View.VISIBLE
            binding.homeContinueVideoProgress.progress =
                ((candidate.lastPositionMs * 1000L) / candidate.durationMs).toInt().coerceIn(0, 1000)
        } else {
            binding.homeContinueVideoProgress.visibility = View.GONE
        }

        VideoArtworkBinder.bind(
            imageView = binding.homeContinueVideoArtwork,
            videoUri = candidate.contentUri,
            artworkCache = viewModel.artworkCache,
            allowArtwork = viewModel.engineSpec.value.artworkAllowed,
            targetWidthPx = 224,
            targetHeightPx = 126
        )
    }

    private fun updateRecentVideosSection(recentVids: List<VideoItem>, allVids: List<VideoItem>) {
        if (_binding == null) return
        val effective = recentVids.ifEmpty { allVids.take(8) }
        if (recentVideosAdapter.currentList != effective) {
            recentVideosAdapter.submitList(effective)
        }
        val vis = if (effective.isNotEmpty()) View.VISIBLE else View.GONE
        binding.sectionRecentVideosHeader.visibility = vis
        binding.rvHomeRecentVideos.visibility = vis
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
