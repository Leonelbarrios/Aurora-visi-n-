package com.example.presentation

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AuroraApplication
import com.example.core.PermissionHelper
import com.example.core.SafPermissionHelper
import com.example.core.SafRegrantOutcome
import com.example.domain.repository.SafFolderAccessStatus
import com.example.data.local.AuroraDatabase
import com.example.data.local.TrackStatsEntity
import com.example.domain.model.AuroraAccentStyle
import com.example.domain.model.AuroraBackdropStyle
import com.example.domain.model.AuroraControlStyle
import com.example.domain.model.AuroraCornerStyle
import com.example.domain.model.AuroraProgressStyle
import com.example.domain.model.AuroraSplashStyle
import com.example.domain.model.AuroraThemePreset
import com.example.domain.model.AuroraUiDensity
import com.example.domain.model.AuroraVisualProfile
import com.example.domain.model.DynamicColorMode
import com.example.domain.model.AlbumGroup
import com.example.domain.model.ArtistGroup
import com.example.domain.model.EqualizerPreset
import com.example.domain.model.EqualizerState
import com.example.domain.model.FolderGroup
import com.example.domain.model.GamingProfile
import com.example.domain.model.GenreGroup
import com.example.domain.model.InterruptionPolicy
import com.example.domain.model.MemoryTelemetry
import com.example.domain.model.NowPlayingArtworkStyle
import com.example.domain.model.PlaybackUiState
import com.example.domain.model.Playlist
import com.example.domain.model.ThemePreference
import com.example.domain.model.Track
import com.example.domain.model.VideoCollection
import com.example.domain.model.VideoFilterTab
import com.example.domain.model.VideoFolderGroup
import com.example.domain.model.VideoHistoryEntry
import com.example.domain.model.VideoItem
import com.example.domain.model.VideoOrientationMode
import com.example.domain.model.VideoSortOrder
import com.example.domain.model.VisualQuality
import com.example.lyrics.LyricsDocument
import com.example.stats.MusicStatsAggregator
import com.example.stats.MusicStatsSummary
import com.example.stats.StatsPeriod
import com.example.ui.common.AuroraPersonalizationRuntime
import com.example.ui.common.AuroraThemeResolver
import com.example.widget.AuroraWidgetDispatcher
import com.example.gaming.AuroraEngineMode
import com.example.gaming.AuroraGamingEngine
import com.example.gaming.GamingEngineSpec
import com.example.performance.GamingRuntimeConfig
import com.example.playback.AuroraPresets
import com.example.preferences.AuroraPrefsSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class LibrarySortOrder(val label: String) {
    RECENT("Recientes"),
    RECENT_PLAYED("Últimas reproducidas"),
    TITLE_ASC("Título A–Z"),
    TITLE_DESC("Título Z–A"),
    ARTIST_ASC("Artista A–Z"),
    ALBUM_ASC("Álbum A–Z"),
    DURATION_DESC("Mayor duración")
}

enum class LibrarySourceFilter(val label: String) {
    ALL("Todas"),
    MEDIASTORE("Memoria / MediaStore"),
    SAF("Carpetas SAF")
}

data class SearchResults(
    val tracks: List<Track> = emptyList(),
    val videos: List<VideoItem> = emptyList(),
    val artists: List<ArtistGroup> = emptyList(),
    val albums: List<AlbumGroup> = emptyList(),
    val folders: List<FolderGroup> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val videoCollections: List<VideoCollection> = emptyList(),
    val totalTracks: Int = tracks.size,
    val totalVideos: Int = videos.size,
    val totalArtists: Int = artists.size,
    val totalAlbums: Int = albums.size,
    val totalFolders: Int = folders.size,
    val totalPlaylists: Int = playlists.size,
    val totalVideoCollections: Int = videoCollections.size
) {
    val isEmpty: Boolean
        get() = tracks.isEmpty() &&
            videos.isEmpty() &&
            artists.isEmpty() &&
            albums.isEmpty() &&
            folders.isEmpty() &&
            playlists.isEmpty() &&
            videoCollections.isEmpty()
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as AuroraApplication
    private val repository = app.musicRepository
    private val videoRepository = app.videoRepository
    private val mediaCoordinator = app.mediaCoordinator
    private val preferences = app.preferences
    private val playback = app.playbackController
    private val gamingController = app.gamingModeController
    private val gamingEngine = app.gamingEngine
    private val eqManager = app.equalizerManager
    private val memoryMonitor = app.memoryMonitor
    private val lyricsRepository = app.lyricsRepository
    val artworkCache = app.artworkCache

    private val _hasAudioPermission = MutableStateFlow(PermissionHelper.hasAudioPermission(application))
    val hasAudioPermission: StateFlow<Boolean> = _hasAudioPermission.asStateFlow()

    private val _hasVideoPermission = MutableStateFlow(PermissionHelper.hasVideoPermission(application))
    val hasVideoPermission: StateFlow<Boolean> = _hasVideoPermission.asStateFlow()

    val activeMediaType = mediaCoordinator.activeMediaType
    val activeVideoSummary = mediaCoordinator.activeVideoSummary

    @Volatile
    private var userOverrodeGamingProfile = false

    @Volatile
    private var sessionRestoreAttempted = false

    private val initialPrefsSnapshot: AuroraPrefsSnapshot = preferences.getInitialSnapshotBlocking()

    val prefs: StateFlow<AuroraPrefsSnapshot> = preferences.prefsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, initialPrefsSnapshot)

    val gamingConfig: StateFlow<GamingRuntimeConfig> = gamingController.config
    val engineSpec: StateFlow<GamingEngineSpec> = gamingEngine.engineSpec

    val playbackState: StateFlow<PlaybackUiState> = playback.state

    val eqState = eqManager.state

    val isScanning: StateFlow<Boolean> = repository.isScanning
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val allTracks: StateFlow<List<Track>> = repository.tracks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val favoriteUris: StateFlow<Set<String>> = repository.favoriteUris
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val favoriteTracks: StateFlow<List<Track>> = combine(allTracks, favoriteUris) { tracks, favs ->
        tracks.filter { it.contentUri in favs }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentlyPlayed: StateFlow<List<Track>> = repository.recentlyPlayed
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentAddedTracks: StateFlow<List<Track>> = allTracks
        .map { list -> list.take(15) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlists: StateFlow<List<Playlist>> = repository.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // --- Phase 6.4: Offline Lyrics State ---
    private val _currentLyrics = MutableStateFlow(LyricsDocument.empty())
    val currentLyrics: StateFlow<LyricsDocument> = _currentLyrics.asStateFlow()

    private val _lyricsLoading = MutableStateFlow(false)
    val lyricsLoading: StateFlow<Boolean> = _lyricsLoading.asStateFlow()

    private var lyricsLoadJob: Job? = null
    private var lastLyricsRequestKey: String? = null

    // --- Phase 6.4: Real Listening Stats State ---
    private val _statsPeriod = MutableStateFlow(StatsPeriod.LAST_30_DAYS)
    val statsPeriod: StateFlow<StatsPeriod> = _statsPeriod.asStateFlow()

    val statsSummary: StateFlow<MusicStatsSummary> = combine(
        _statsPeriod,
        allTracks,
        repository.allTrackStats,
        repository.listeningEvents
    ) { period, tracks, stats, events ->
        MusicStatsAggregator.compute(
            period = period,
            allTracks = tracks,
            allStats = stats,
            events = events
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            MusicStatsSummary(period = StatsPeriod.LAST_30_DAYS)
        )

    // --- Phase 6.4: Equalizer Restore Snapshot ---
    private var previousEqSnapshot: EqualizerState? = null
    private val _canRestorePreviousEq = MutableStateFlow(false)
    val canRestorePreviousEq: StateFlow<Boolean> = _canRestorePreviousEq.asStateFlow()

    // --- Video State Flows ---
    val isScanningVideos: StateFlow<Boolean> = videoRepository.isScanning
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val revokedVideoSafFolders: StateFlow<List<SafFolderAccessStatus>> = videoRepository.revokedVideoSafFolders
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _safStatusMessage = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val safStatusMessage: SharedFlow<String> = _safStatusMessage.asSharedFlow()

    val allVideos: StateFlow<List<VideoItem>> = videoRepository.videos
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val videoHistory: StateFlow<List<VideoHistoryEntry>> = videoRepository.history
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val favoriteVideoUris: StateFlow<Set<String>> = videoRepository.favoriteVideoUris
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val videoCollections: StateFlow<List<VideoCollection>> = videoRepository.videoCollections
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val continueWatchingVideos: StateFlow<List<VideoItem>> = allVideos
        .map { list ->
            list.filter { it.hasMeaningfulResume }
                .sortedByDescending { it.lastPlayedAtMs }
        }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentVideos: StateFlow<List<VideoItem>> = allVideos
        .map { list ->
            list.filter { it.lastPlayedAtMs > 0L }
                .sortedByDescending { it.lastPlayedAtMs }
                .take(20)
        }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val videoFolders: StateFlow<List<VideoFolderGroup>> = allVideos
        .map { videos ->
            videos.groupBy { it.folderPath }
                .entries
                .sortedBy { it.value.firstOrNull()?.folderName?.lowercase() ?: "" }
                .map { (path, list) ->
                    val first = list.first()
                    VideoFolderGroup(
                        name = first.folderName,
                        path = path,
                        isSafTree = first.isSafSource,
                        treeUri = if (first.isSafSource) path else null,
                        videos = list
                    )
                }
        }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val artists: StateFlow<List<ArtistGroup>> = allTracks
        .map { tracks -> com.example.core.LocalSearchEngine.groupArtists(tracks) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val albums: StateFlow<List<AlbumGroup>> = allTracks
        .map { tracks -> com.example.core.LocalSearchEngine.groupAlbums(tracks) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val folders: StateFlow<List<FolderGroup>> = allTracks
        .map { tracks -> com.example.core.LocalSearchEngine.groupFolders(tracks) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val genres: StateFlow<List<GenreGroup>> = allTracks
        .map { tracks ->
            tracks.groupBy { it.genre }
                .entries
                .sortedBy { com.example.core.LocalSearchEngine.normalize(it.key) }
                .map { (name, list) -> GenreGroup(name = name, tracks = list) }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _librarySortOrder = MutableStateFlow(
        runCatching { LibrarySortOrder.valueOf(initialPrefsSnapshot.librarySortOrder) }
            .getOrDefault(LibrarySortOrder.RECENT)
    )
    val librarySortOrder: StateFlow<LibrarySortOrder> = _librarySortOrder.asStateFlow()

    private val _librarySourceFilter = MutableStateFlow(LibrarySourceFilter.ALL)
    val librarySourceFilter: StateFlow<LibrarySourceFilter> = _librarySourceFilter.asStateFlow()

    private val _libraryAlbumsGrid = MutableStateFlow(initialPrefsSnapshot.libraryAlbumsGrid)
    val libraryAlbumsGrid: StateFlow<Boolean> = _libraryAlbumsGrid.asStateFlow()

    private val _libraryArtistsGrid = MutableStateFlow(initialPrefsSnapshot.libraryArtistsGrid)
    val libraryArtistsGrid: StateFlow<Boolean> = _libraryArtistsGrid.asStateFlow()

    private val _libraryQuery = MutableStateFlow("")
    val libraryQuery: StateFlow<String> = _libraryQuery.asStateFlow()

    val filteredLibraryTracks: StateFlow<List<Track>> = combine(
        allTracks,
        recentlyPlayed,
        _librarySortOrder,
        _librarySourceFilter,
        _libraryQuery
    ) { tracks, recent, sortOrder, sourceFilter, query ->
        applyLibraryTransform(tracks, sortOrder, sourceFilter, query, recent)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _videoFilterTab = MutableStateFlow(VideoFilterTab.ALL)
    val videoFilterTab: StateFlow<VideoFilterTab> = _videoFilterTab.asStateFlow()

    private val _videoSortOrder = MutableStateFlow(VideoSortOrder.RECENT)
    val videoSortOrder: StateFlow<VideoSortOrder> = _videoSortOrder.asStateFlow()

    private val _videoQuery = MutableStateFlow("")
    val videoQuery: StateFlow<String> = _videoQuery.asStateFlow()

    private val _videoGridMode = MutableStateFlow(true)
    val videoGridMode: StateFlow<Boolean> = _videoGridMode.asStateFlow()

    val filteredVideos: StateFlow<List<VideoItem>> = combine(
        allVideos,
        _videoFilterTab,
        _videoSortOrder,
        _videoQuery
    ) { videos, filterTab, sortOrder, query ->
        applyVideoTransform(videos, filterTab, sortOrder, query)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchHistory = MutableStateFlow(initialPrefsSnapshot.searchHistory)
    val searchHistory: StateFlow<List<String>> = _searchHistory.asStateFlow()

    val searchResults: StateFlow<SearchResults> = combine(
        _searchQuery,
        allTracks,
        artists,
        albums,
        folders,
        playlists,
        allVideos,
        videoCollections
    ) { values ->
        val query = values[0] as String
        @Suppress("UNCHECKED_CAST")
        val tracks = values[1] as List<Track>
        @Suppress("UNCHECKED_CAST")
        val artistList = values[2] as List<ArtistGroup>
        @Suppress("UNCHECKED_CAST")
        val albumList = values[3] as List<AlbumGroup>
        @Suppress("UNCHECKED_CAST")
        val folderList = values[4] as List<FolderGroup>
        @Suppress("UNCHECKED_CAST")
        val playlistList = values[5] as List<Playlist>
        @Suppress("UNCHECKED_CAST")
        val videoList = values[6] as List<VideoItem>
        @Suppress("UNCHECKED_CAST")
        val vColList = values[7] as List<VideoCollection>

        com.example.core.LocalSearchEngine.search(
            query = query,
            tracks = tracks,
            videos = videoList,
            artists = artistList,
            albums = albumList,
            folders = folderList,
            playlists = playlistList,
            videoCollections = vColList
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SearchResults())

    private val _memoryTelemetry = MutableStateFlow(MemoryTelemetry())
    val memoryTelemetry: StateFlow<MemoryTelemetry> = _memoryTelemetry.asStateFlow()

    private val _bottomChromeInsetPx = MutableStateFlow(0)
    val bottomChromeInsetPx: StateFlow<Int> = _bottomChromeInsetPx.asStateFlow()

    fun updateBottomChromeInset(insetPx: Int) {
        val normalized = insetPx.coerceAtLeast(0)
        if (_bottomChromeInsetPx.value != normalized) {
            _bottomChromeInsetPx.value = normalized
        }
    }

    fun applyLibraryTransform(
        tracks: List<Track>,
        sortOrder: LibrarySortOrder = _librarySortOrder.value,
        sourceFilter: LibrarySourceFilter = _librarySourceFilter.value,
        query: String = _libraryQuery.value,
        recentOrder: List<Track> = recentlyPlayed.value
    ): List<Track> {
        val bySource = when (sourceFilter) {
            LibrarySourceFilter.ALL -> tracks
            LibrarySourceFilter.MEDIASTORE -> tracks.filterNot { it.isSafSource }
            LibrarySourceFilter.SAF -> tracks.filter { it.isSafSource }
        }
        val q = com.example.core.LocalSearchEngine.normalize(query)
        val byQuery = if (q.isEmpty()) {
            bySource
        } else {
            bySource.filter {
                com.example.core.LocalSearchEngine.matches(it.title, q) ||
                    com.example.core.LocalSearchEngine.matches(it.artist, q) ||
                    com.example.core.LocalSearchEngine.matches(it.album, q) ||
                    com.example.core.LocalSearchEngine.matches(it.folderName, q)
            }
        }
        return when (sortOrder) {
            LibrarySortOrder.RECENT -> byQuery.sortedByDescending { it.dateAddedSec }
            LibrarySortOrder.RECENT_PLAYED -> {
                if (recentOrder.isEmpty()) {
                    byQuery.sortedByDescending { it.dateAddedSec }
                } else {
                    val rankByUri = HashMap<String, Int>(recentOrder.size)
                    recentOrder.forEachIndexed { idx, track ->
                        rankByUri.putIfAbsent(track.contentUri, idx)
                    }
                    byQuery.sortedWith(
                        compareBy<Track>(
                            { rankByUri[it.contentUri] ?: Int.MAX_VALUE },
                            { -it.dateAddedSec }
                        )
                    )
                }
            }
            LibrarySortOrder.TITLE_ASC -> byQuery.sortedBy {
                com.example.core.LocalSearchEngine.normalize(it.title)
            }
            LibrarySortOrder.TITLE_DESC -> byQuery.sortedByDescending {
                com.example.core.LocalSearchEngine.normalize(it.title)
            }
            LibrarySortOrder.ARTIST_ASC -> byQuery.sortedWith(
                compareBy(
                    { com.example.core.LocalSearchEngine.normalize(it.artist) },
                    { com.example.core.LocalSearchEngine.normalize(it.title) }
                )
            )
            LibrarySortOrder.ALBUM_ASC -> byQuery.sortedWith(
                compareBy(
                    { com.example.core.LocalSearchEngine.normalize(it.album) },
                    { it.albumId },
                    { com.example.core.LocalSearchEngine.normalize(it.title) }
                )
            )
            LibrarySortOrder.DURATION_DESC -> byQuery.sortedByDescending { it.durationMs }
        }
    }

    fun applyVideoTransform(
        videos: List<VideoItem>,
        filterTab: VideoFilterTab = _videoFilterTab.value,
        sortOrder: VideoSortOrder = _videoSortOrder.value,
        query: String = _videoQuery.value
    ): List<VideoItem> {
        val byTab = when (filterTab) {
            VideoFilterTab.ALL, VideoFilterTab.FOLDERS -> videos
            VideoFilterTab.RECENT -> videos.filter { it.lastPlayedAtMs > 0L }
            VideoFilterTab.FAVORITES -> videos.filter { it.isFavorite }
            VideoFilterTab.CONTINUE -> videos.filter { it.hasMeaningfulResume }
        }
        val q = query.trim().lowercase()
        val byQuery = if (q.isEmpty()) {
            byTab
        } else {
            byTab.filter {
                it.title.lowercase().contains(q) ||
                    it.displayName.lowercase().contains(q) ||
                    it.folderName.lowercase().contains(q)
            }
        }
        return when (sortOrder) {
            VideoSortOrder.RECENT -> {
                if (filterTab == VideoFilterTab.RECENT || filterTab == VideoFilterTab.CONTINUE) {
                    byQuery.sortedByDescending { it.lastPlayedAtMs }
                } else {
                    byQuery.sortedByDescending { it.dateAddedSec }
                }
            }
            VideoSortOrder.NAME_ASC -> byQuery.sortedBy { it.title.lowercase() }
            VideoSortOrder.DURATION_DESC -> byQuery.sortedByDescending { it.durationMs }
            VideoSortOrder.SIZE_DESC -> byQuery.sortedByDescending { it.sizeBytes }
        }
    }

    init {
        playback.setOnTrackPlayedListener { track ->
            viewModelScope.launch {
                repository.recordTrackPlayed(track)
            }
        }
        playback.setOnListeningDeltaListener { delta ->
            viewModelScope.launch(Dispatchers.IO) {
                repository.recordListeningDelta(delta)
            }
        }

        // Synchronize personalization, visual quality, and gaming engine before first frame renders
        AuroraPersonalizationRuntime.syncFromPrefs(initialPrefsSnapshot)
        gamingController.updateVisualQuality(initialPrefsSnapshot.visualQuality)
        gamingController.applyProfile(initialPrefsSnapshot.gamingProfile)
        gamingEngine.syncFromProfile(initialPrefsSnapshot.gamingProfile)

        // Sync initial EQ and audio balance without blocking main thread
        viewModelScope.launch {
            val initial = preferences.getSnapshot()
            val activeProfile = if (userOverrodeGamingProfile) {
                gamingConfig.value.profile
            } else {
                gamingController.updateVisualQuality(initial.visualQuality)
                gamingController.applyProfile(initial.gamingProfile)
                gamingEngine.syncFromProfile(initial.gamingProfile)
                initial.gamingProfile
            }
            val effectiveEqEnabled = initial.eqEnabled && activeProfile != GamingProfile.EXTREME
            val effectiveBalance = if (activeProfile == GamingProfile.EXTREME) 0f else initial.eqBalance
            eqManager.applyConfig(
                eqManager.state.value.copy(
                    enabled = effectiveEqEnabled,
                    activePresetId = initial.eqPresetId,
                    bandLevelsMb = initial.eqBandLevelsMb,
                    bassBoostStrength = initial.eqBassStrength,
                    virtualizerStrength = initial.eqVirtualizerStrength,
                    balance = initial.eqBalance
                )
            )
            playback.syncBalance(effectiveBalance)
        }

        // Keep runtime personalization synchronized immediately
        viewModelScope.launch {
            prefs.collect { snap ->
                AuroraPersonalizationRuntime.syncFromPrefs(snap)
            }
        }

        // Keep controller track lookup updated and restore last session once when idle
        viewModelScope.launch {
            allTracks.collect { tracks ->
                playback.updateTrackCatalog(tracks)
                if (!sessionRestoreAttempted && tracks.isNotEmpty()) {
                    sessionRestoreAttempted = true
                    val snap = preferences.getSnapshot()
                    if (snap.autoResumeOnStart) {
                        playback.restoreLastSessionIfAvailable(tracks, snap.lastTrackUri, snap.lastPositionMs)
                    }
                }
            }
        }

        playback.connect()
        viewModelScope.launch {
            val snap = preferences.getSnapshot()
            if (_hasAudioPermission.value || snap.safFolderUris.isNotEmpty()) {
                repository.scanLibrary(incremental = false)
            }
            if (_hasVideoPermission.value || snap.videoSafFolderUris.isNotEmpty()) {
                videoRepository.scanVideos(incremental = false)
            }
        }
    }

    fun onForeground() {
        playback.connect()
        playback.onUiVisibilityChanged(true)
        _hasAudioPermission.value = PermissionHelper.hasAudioPermission(app)
        _hasVideoPermission.value = PermissionHelper.hasVideoPermission(app)
        viewModelScope.launch {
            videoRepository.validateVideoSafAccess()
        }
    }

    fun onBackground() {
        playback.onUiVisibilityChanged(false)
        playback.disconnectIfIdle()
    }

    fun onAudioPermissionResult(granted: Boolean) {
        _hasAudioPermission.value = granted
        if (granted) {
            viewModelScope.launch {
                repository.scanLibrary(incremental = false)
            }
        }
    }

    fun onVideoPermissionResult(granted: Boolean) {
        _hasVideoPermission.value = granted
        if (granted) {
            viewModelScope.launch {
                videoRepository.scanVideos(incremental = false)
            }
        }
    }

    fun rescanLibrary(incremental: Boolean = true) {
        viewModelScope.launch {
            repository.scanLibrary(incremental = incremental)
        }
    }

    fun rescanVideos(incremental: Boolean = true) {
        viewModelScope.launch {
            videoRepository.scanVideos(incremental = incremental)
        }
    }

    fun addSafFolder(uri: Uri) {
        viewModelScope.launch {
            val persisted = SafPermissionHelper.takePersistableReadPermission(app, uri)
            if (!persisted) {
                _safStatusMessage.tryEmit(
                    "No se pudo conservar el permiso persistente de la carpeta de música. Vuelve a seleccionarla."
                )
                return@launch
            }
            preferences.addSafFolder(uri.toString())
            repository.scanLibrary(incremental = false)
        }
    }

    fun removeSafFolder(uriStr: String) {
        viewModelScope.launch {
            preferences.removeSafFolder(uriStr)
            val videoSafs = preferences.getSnapshot().videoSafFolderUris
            SafPermissionHelper.releasePersistableReadPermissionIfUnused(app, uriStr, videoSafs)
            repository.scanLibrary(incremental = false)
        }
    }

    fun addVideoSafFolder(uri: Uri) {
        viewModelScope.launch {
            val persisted = SafPermissionHelper.takePersistableReadPermission(app, uri)
            if (!persisted) {
                _safStatusMessage.tryEmit(
                    "No se pudo conservar el permiso persistente de la carpeta de vídeo. Vuelve a seleccionarla."
                )
                return@launch
            }
            preferences.addVideoSafFolder(uri.toString())
            videoRepository.validateVideoSafAccess()
            videoRepository.scanVideos(incremental = false)
        }
    }

    fun regrantVideoSafFolder(expectedTreeUri: String?, selectedUri: Uri) {
        viewModelScope.launch {
            regrantVideoSafFolderResult(expectedTreeUri, selectedUri)
        }
    }

    suspend fun regrantVideoSafFolderResult(
        expectedTreeUri: String?,
        selectedUri: Uri
    ): SafRegrantOutcome {
        val persisted = SafPermissionHelper.takePersistableReadPermission(app, selectedUri)
        if (!persisted) {
            _safStatusMessage.tryEmit(
                "No se pudo conservar el permiso persistente de la carpeta de vídeo. Vuelve a seleccionarla."
            )
            return SafRegrantOutcome.NoPermissionPersisted
        }
        val selectedStr = selectedUri.toString()
        val snap = preferences.getSnapshot()
        if (!expectedTreeUri.isNullOrBlank() &&
            !SafPermissionHelper.isSameSafTree(expectedTreeUri, selectedStr)
        ) {
            val usedByAnyLibrary = snap.safFolderUris + snap.videoSafFolderUris
            SafPermissionHelper.releasePersistableReadPermissionIfUnused(
                app,
                selectedStr,
                usedByAnyLibrary
            )
            _safStatusMessage.tryEmit(
                "Carpeta incorrecta. Selecciona nuevamente la carpeta original cuyo permiso SAF se perdió."
            )
            return SafRegrantOutcome.WrongFolderSelected(
                expectedTreeUri = expectedTreeUri,
                selectedTreeUri = selectedStr
            )
        }
        val canonicalToSave = expectedTreeUri?.takeIf { it.isNotBlank() } ?: selectedStr
        preferences.addVideoSafFolder(canonicalToSave)
        videoRepository.validateVideoSafAccess()
        videoRepository.scanVideos(incremental = false)
        return SafRegrantOutcome.Recovered(canonicalToSave)
    }

    fun removeVideoSafFolder(uriStr: String) {
        viewModelScope.launch {
            preferences.removeVideoSafFolder(uriStr)
            val audioSafs = preferences.getSnapshot().safFolderUris
            SafPermissionHelper.releasePersistableReadPermissionIfUnused(app, uriStr, audioSafs)
            videoRepository.validateVideoSafAccess()
            videoRepository.scanVideos(incremental = false)
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun addSearchHistory(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        _searchHistory.value = com.example.core.LocalSearchEngine.mergeSearchHistory(
            _searchHistory.value,
            trimmed
        )
        viewModelScope.launch {
            preferences.addSearchHistory(trimmed)
        }
    }

    fun removeSearchHistoryItem(query: String) {
        _searchHistory.value = com.example.core.LocalSearchEngine.removeFromSearchHistory(
            _searchHistory.value,
            query
        )
        viewModelScope.launch {
            preferences.removeSearchHistoryItem(query)
        }
    }

    fun clearSearchHistory() {
        _searchHistory.value = emptyList()
        viewModelScope.launch {
            preferences.clearSearchHistory()
        }
    }

    fun setLibrarySortOrder(order: LibrarySortOrder) {
        _librarySortOrder.value = order
        viewModelScope.launch {
            preferences.setLibrarySortOrder(order.name)
        }
    }

    fun toggleLibraryAlbumsViewMode() {
        val next = !_libraryAlbumsGrid.value
        _libraryAlbumsGrid.value = next
        viewModelScope.launch {
            preferences.setLibraryAlbumsGrid(next)
        }
    }

    fun toggleLibraryArtistsViewMode() {
        val next = !_libraryArtistsGrid.value
        _libraryArtistsGrid.value = next
        viewModelScope.launch {
            preferences.setLibraryArtistsGrid(next)
        }
    }

    fun setLibrarySourceFilter(filter: LibrarySourceFilter) {
        _librarySourceFilter.value = filter
    }

    fun updateLibraryQuery(query: String) {
        _libraryQuery.value = query
    }

    fun setVideoFilterTab(tab: VideoFilterTab) {
        _videoFilterTab.value = tab
    }

    fun setVideoSortOrder(order: VideoSortOrder) {
        _videoSortOrder.value = order
    }

    fun updateVideoQuery(query: String) {
        _videoQuery.value = query
    }

    fun toggleVideoViewMode() {
        _videoGridMode.value = !_videoGridMode.value
    }

    fun setVideoGridMode(isGrid: Boolean) {
        _videoGridMode.value = isGrid
    }

    // Playback actions
    fun playTracks(tracks: List<Track>, startIndex: Int = 0) = playback.playTracks(tracks, startIndex)
    fun togglePlayPause() = playback.togglePlayPause()
    fun togglePlayPauseOrStart() {
        val pb = playback.state.value
        val library = allTracks.value
        if (pb.currentTrack == null && library.isNotEmpty()) {
            playback.playTracks(library, 0)
        } else {
            playback.togglePlayPause()
        }
    }
    fun nextTrack() = playback.next()
    fun previousTrack() = playback.previous()
    fun seekTo(positionMs: Long) = playback.seekTo(positionMs)
    fun toggleShuffle() = playback.toggleShuffle()
    fun cycleRepeatMode() = playback.cycleRepeatMode()
    fun setVolume(volume: Float) = playback.setVolume(volume)
    fun addToQueueNext(track: Track) = playback.addToQueueNext(track)
    fun addToQueueEnd(track: Track) = playback.addToQueueEnd(track)
    fun addTracksToQueueEnd(tracks: List<Track>) = playback.addTracksToQueueEnd(tracks)
    fun moveQueueItem(from: Int, to: Int) = playback.moveQueueItem(from, to)
    fun removeFromQueue(index: Int) = playback.removeFromQueue(index)
    fun jumpToQueueIndex(index: Int) = playback.jumpToQueueIndex(index)
    fun shuffleUpcomingQueue() = playback.shuffleUpcomingQueue()
    fun clearUpcomingQueue() = playback.clearUpcomingQueue()
    fun startSleepTimer(minutes: Int) = playback.startSleepTimer(minutes)
    fun toggleSleepAfterCurrentTrack() = playback.toggleSleepAfterCurrentTrack()
    fun cancelSleepTimer() = playback.cancelSleepTimer()
    fun setAudioPlaybackSpeed(speed: Float) = playback.setPlaybackSpeed(speed)
    fun setSkipSilenceEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setSkipSilenceEnabled(enabled)
            playback.syncSkipSilence(enabled && gamingConfig.value.profile != GamingProfile.EXTREME)
        }
    }
    fun setAutoResumeOnStart(enabled: Boolean) {
        viewModelScope.launch { preferences.setAutoResumeOnStart(enabled) }
    }
    fun clearPlaybackError() = playback.clearError()

    // Favorites & Playlists
    fun toggleFavorite(trackUri: String) {
        viewModelScope.launch { repository.toggleFavorite(trackUri) }
    }

    fun addTracksToFavorites(trackUris: Collection<String>) {
        if (trackUris.isEmpty()) return
        viewModelScope.launch {
            val existing = favoriteUris.value
            trackUris.filterNot { it in existing }.forEach { uri ->
                repository.toggleFavorite(uri)
            }
        }
    }

    fun addTracksToPlaylist(playlistId: Long, trackUris: Collection<String>) {
        if (trackUris.isEmpty()) return
        viewModelScope.launch {
            trackUris.forEach { uri ->
                repository.addTrackToPlaylist(playlistId, uri)
            }
        }
    }

    fun createPlaylist(name: String) {
        viewModelScope.launch { repository.createPlaylist(name) }
    }

    fun createPlaylistAndAddTrack(name: String, trackUri: String) {
        viewModelScope.launch {
            val id = repository.createPlaylist(name)
            repository.addTrackToPlaylist(id, trackUri)
        }
    }

    fun createPlaylistAndAddTracks(name: String, trackUris: List<String>) {
        if (trackUris.isEmpty()) return
        viewModelScope.launch {
            val id = repository.createPlaylist(name)
            trackUris.forEach { uri ->
                repository.addTrackToPlaylist(id, uri)
            }
        }
    }

    fun renamePlaylist(playlistId: Long, newName: String) {
        viewModelScope.launch { repository.renamePlaylist(playlistId, newName) }
    }

    fun deletePlaylist(playlistId: Long) {
        viewModelScope.launch { repository.deletePlaylist(playlistId) }
    }

    fun addTrackToPlaylist(playlistId: Long, trackUri: String) {
        viewModelScope.launch { repository.addTrackToPlaylist(playlistId, trackUri) }
    }

    fun removeTrackFromPlaylist(playlistId: Long, trackUri: String) {
        viewModelScope.launch { repository.removeTrackFromPlaylist(playlistId, trackUri) }
    }

    fun reorderPlaylistTrack(playlistId: Long, fromIndex: Int, toIndex: Int) {
        viewModelScope.launch { repository.reorderPlaylistTrack(playlistId, fromIndex, toIndex) }
    }

    // Video Favorites, History, Collections & Preferences
    fun toggleFavoriteVideo(video: VideoItem) {
        viewModelScope.launch { videoRepository.toggleFavoriteVideo(video.contentUri, video.title) }
    }

    fun forgetVideoProgress(videoUri: String) {
        viewModelScope.launch { videoRepository.forgetVideoProgress(videoUri) }
    }

    fun clearVideoHistory() {
        viewModelScope.launch { videoRepository.clearVideoHistory() }
    }

    fun removeDeletedVideoRecord(videoUri: String) {
        viewModelScope.launch {
            artworkCache.evictVideoThumbnail(videoUri)
            videoRepository.removeDeletedVideo(videoUri)
        }
    }

    suspend fun deleteSafOrLegacyVideo(video: VideoItem): Boolean {
        val uri = runCatching { Uri.parse(video.contentUri) }.getOrNull() ?: return false
        val deleted = kotlinx.coroutines.withContext(Dispatchers.IO) {
            if (video.isSafSource) {
                runCatching {
                    androidx.documentfile.provider.DocumentFile.fromSingleUri(app, uri)?.delete() == true
                }.getOrDefault(false)
            } else {
                runCatching {
                    app.contentResolver.delete(uri, null, null) > 0
                }.getOrDefault(false)
            }
        }
        if (deleted) {
            artworkCache.evictVideoThumbnail(video.contentUri)
            videoRepository.removeDeletedVideo(video.contentUri)
        }
        return deleted
    }

    fun onVideoDeletedConfirmed(videoUri: String) {
        viewModelScope.launch {
            artworkCache.evictVideoThumbnail(videoUri)
            videoRepository.removeDeletedVideo(videoUri)
        }
    }

    fun evictVideoThumbnail(videoUri: String) {
        artworkCache.evictVideoThumbnail(videoUri)
        refreshMemoryTelemetry()
    }

    fun createVideoCollection(name: String) {
        viewModelScope.launch { videoRepository.createVideoCollection(name) }
    }

    fun createVideoCollectionAndAddVideo(name: String, videoUri: String) {
        viewModelScope.launch {
            val id = videoRepository.createVideoCollection(name)
            videoRepository.addVideoToCollection(id, videoUri)
        }
    }

    fun renameVideoCollection(collectionId: Long, newName: String) {
        viewModelScope.launch { videoRepository.renameVideoCollection(collectionId, newName) }
    }

    fun deleteVideoCollection(collectionId: Long) {
        viewModelScope.launch { videoRepository.deleteVideoCollection(collectionId) }
    }

    fun addVideoToCollection(collectionId: Long, videoUri: String) {
        viewModelScope.launch { videoRepository.addVideoToCollection(collectionId, videoUri) }
    }

    fun addVideosToCollection(collectionId: Long, videoUris: Collection<String>) {
        if (videoUris.isEmpty()) return
        viewModelScope.launch { videoRepository.addVideosToCollection(collectionId, videoUris) }
    }

    fun removeVideoFromCollection(collectionId: Long, videoUri: String) {
        viewModelScope.launch { videoRepository.removeVideoFromCollection(collectionId, videoUri) }
    }

    fun reorderVideoCollectionItem(collectionId: Long, fromIndex: Int, toIndex: Int) {
        viewModelScope.launch { videoRepository.reorderVideoCollectionItem(collectionId, fromIndex, toIndex) }
    }

    fun setVideoDefaultSpeed(speed: Float) {
        viewModelScope.launch { preferences.setVideoDefaultSpeed(speed) }
    }

    fun setVideoSeekSeconds(seconds: Int) {
        viewModelScope.launch { preferences.setVideoSeekSeconds(seconds) }
    }

    fun setVideoGesturesEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setVideoGesturesEnabled(enabled) }
    }

    fun setVideoOrientationMode(mode: VideoOrientationMode) {
        viewModelScope.launch { preferences.setVideoOrientationMode(mode) }
    }

    fun setVideoSubtitleScale(scale: Float) {
        viewModelScope.launch { preferences.setVideoSubtitleScale(scale) }
    }

    fun setVideoSubtitlesEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setVideoSubtitlesEnabled(enabled) }
    }

    fun setVideoResumePrompt(enabled: Boolean) {
        viewModelScope.launch { preferences.setVideoResumePrompt(enabled) }
    }

    fun setVideoPipEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setVideoPipEnabled(enabled) }
    }

    // Gaming Mode & Settings
    fun setGamingProfile(profile: GamingProfile) {
        userOverrodeGamingProfile = true
        gamingController.applyProfile(profile)
        gamingEngine.syncFromProfile(profile)
        val saved = prefs.value
        if (profile == GamingProfile.EXTREME) {
            eqManager.applyConfig(eqState.value.copy(enabled = false))
            playback.syncBalance(0f)
            playback.syncSkipSilence(false)
            lyricsRepository.clearCache()
        } else {
            eqManager.applyConfig(
                eqState.value.copy(
                    enabled = saved.eqEnabled,
                    activePresetId = saved.eqPresetId,
                    bandLevelsMb = saved.eqBandLevelsMb,
                    bassBoostStrength = saved.eqBassStrength,
                    virtualizerStrength = saved.eqVirtualizerStrength,
                    balance = saved.eqBalance
                )
            )
            playback.syncBalance(saved.eqBalance)
            playback.syncSkipSilence(saved.skipSilenceEnabled)
        }
        viewModelScope.launch(Dispatchers.IO) {
            preferences.setGamingProfile(profile)
            if (profile != GamingProfile.OFF) {
                AuroraDatabase.getInstance(app).shrinkMemory()
            }
        }
        refreshMemoryTelemetry()
    }

    fun setEngineMode(mode: AuroraEngineMode) {
        val profile = when (mode) {
            AuroraEngineMode.PREMIUM_MODE -> GamingProfile.OFF
            AuroraEngineMode.GAMING_BALANCED -> GamingProfile.BALANCED
            AuroraEngineMode.GAMING_EXTREME -> GamingProfile.EXTREME
        }
        setGamingProfile(profile)
    }

    fun toggleQuickGamingMode() {
        val next = when (gamingConfig.value.profile) {
            GamingProfile.OFF -> GamingProfile.EXTREME
            GamingProfile.BALANCED -> GamingProfile.EXTREME
            GamingProfile.EXTREME -> GamingProfile.OFF
        }
        setGamingProfile(next)
    }

    fun setThemePreference(theme: ThemePreference) {
        viewModelScope.launch { preferences.setThemePreference(theme) }
    }

    fun setAccentStyle(accent: AuroraAccentStyle) {
        viewModelScope.launch { preferences.setAccentStyle(accent) }
    }

    fun setBackdropStyle(backdrop: AuroraBackdropStyle) {
        viewModelScope.launch { preferences.setBackdropStyle(backdrop) }
    }

    fun setGlassSurfaceAlpha(alpha: Float) {
        viewModelScope.launch { preferences.setGlassSurfaceAlpha(alpha) }
    }

    fun setCornerStyle(corner: AuroraCornerStyle) {
        viewModelScope.launch { preferences.setCornerStyle(corner) }
    }

    fun setUiDensity(density: AuroraUiDensity) {
        viewModelScope.launch { preferences.setUiDensity(density) }
    }

    fun setArtworkStyle(style: NowPlayingArtworkStyle) {
        viewModelScope.launch { preferences.setArtworkStyle(style) }
    }

    fun setSplashStyle(style: AuroraSplashStyle) {
        viewModelScope.launch { preferences.setSplashStyle(style) }
    }

    fun setNavLabelsVisible(visible: Boolean) {
        viewModelScope.launch { preferences.setNavLabelsVisible(visible) }
    }

    fun setMiniArtworkVisible(visible: Boolean) {
        viewModelScope.launch { preferences.setMiniArtworkVisible(visible) }
    }

    fun setSpecularBordersEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setSpecularBordersEnabled(enabled) }
    }

    fun applyPersonalizationPreset(
        theme: ThemePreference,
        accent: AuroraAccentStyle,
        backdrop: AuroraBackdropStyle,
        glassAlpha: Float,
        corner: AuroraCornerStyle,
        density: AuroraUiDensity,
        artworkStyle: NowPlayingArtworkStyle,
        splashStyle: AuroraSplashStyle
    ) {
        viewModelScope.launch {
            preferences.applyPersonalizationPreset(
                theme = theme,
                accent = accent,
                backdrop = backdrop,
                glassAlpha = glassAlpha,
                corner = corner,
                density = density,
                artworkStyle = artworkStyle,
                splashStyle = splashStyle
            )
        }
    }

    fun resetPersonalizationDefaults() {
        viewModelScope.launch {
            preferences.resetPersonalizationDefaults()
            AuroraWidgetDispatcher.refreshFromCacheOrIdle(getApplication())
        }
    }

    // Phase 6.5: Advanced Themes, Dynamic Color Mode, Visual Profiles, Player & Widgets
    fun setThemePreset(preset: AuroraThemePreset) {
        viewModelScope.launch {
            preferences.setThemePreset(preset)
            AuroraWidgetDispatcher.refreshFromCacheOrIdle(getApplication())
        }
    }

    fun setDynamicColorMode(mode: DynamicColorMode) {
        viewModelScope.launch { preferences.setDynamicColorMode(mode) }
    }

    fun setManualAccentArgb(argb: Int) {
        viewModelScope.launch { preferences.setManualAccentArgb(argb) }
    }

    fun setNpShowSecondaryInfo(visible: Boolean) {
        viewModelScope.launch { preferences.setNpShowSecondaryInfo(visible) }
    }

    fun setNpShowLyricsPreview(visible: Boolean) {
        viewModelScope.launch { preferences.setNpShowLyricsPreview(visible) }
    }

    fun setNpCompactLayout(compact: Boolean) {
        viewModelScope.launch { preferences.setNpCompactLayout(compact) }
    }

    fun setNpProgressStyle(style: AuroraProgressStyle) {
        viewModelScope.launch { preferences.setNpProgressStyle(style) }
    }

    fun setNpControlStyle(style: AuroraControlStyle) {
        viewModelScope.launch { preferences.setNpControlStyle(style) }
    }

    fun setDecorativeIntensity(intensity: Float) {
        viewModelScope.launch { preferences.setDecorativeIntensity(intensity) }
    }

    fun setAnimationsEnabledPref(enabled: Boolean) {
        viewModelScope.launch { preferences.setAnimationsEnabledPref(enabled) }
    }

    fun setMiniCompactMode(compact: Boolean) {
        viewModelScope.launch { preferences.setMiniCompactMode(compact) }
    }

    fun setWidgetsShowArtwork(show: Boolean) {
        viewModelScope.launch {
            preferences.setWidgetsShowArtwork(show)
            AuroraWidgetDispatcher.refreshFromCacheOrIdle(getApplication())
        }
    }

    fun setWidgetsCompactProgress(show: Boolean) {
        viewModelScope.launch {
            preferences.setWidgetsCompactProgress(show)
            AuroraWidgetDispatcher.refreshFromCacheOrIdle(getApplication())
        }
    }

    fun applyVisualProfile(profile: AuroraVisualProfile) {
        val spec = AuroraThemeResolver.specForVisualProfile(profile)
        viewModelScope.launch {
            preferences.applyVisualProfile(spec)
            AuroraWidgetDispatcher.refreshFromCacheOrIdle(getApplication())
        }
    }

    fun refreshHomeWidgets() {
        AuroraWidgetDispatcher.refreshFromCacheOrIdle(getApplication())
    }

    fun setVisualQuality(quality: VisualQuality) {
        gamingController.updateVisualQuality(quality)
        viewModelScope.launch { preferences.setVisualQuality(quality) }
    }

    fun setInterruptionPolicy(policy: InterruptionPolicy) {
        viewModelScope.launch {
            preferences.setInterruptionPolicy(policy)
            playback.syncInterruptionPolicy(policy)
        }
    }

    // Equalizer
    fun setEqEnabled(enabled: Boolean) {
        val updated = eqState.value.copy(enabled = enabled)
        saveAndApplyEq(updated)
    }

    fun selectEqPreset(preset: EqualizerPreset) {
        val current = eqState.value
        capturePreviousEqSnapshot(current)
        val bands = List(current.bandLevelsMb.size) { idx ->
            preset.bandOffsetsMb.getOrElse(idx) { 0 }.coerceIn(current.minLevelMb, current.maxLevelMb)
        }
        val updated = current.copy(
            enabled = true,
            activePresetId = preset.id,
            bandLevelsMb = bands,
            bassBoostStrength = preset.bassBoost,
            virtualizerStrength = preset.virtualizer
        )
        saveAndApplyEq(updated)
    }

    fun setEqBandLevel(bandIndex: Int, levelMb: Int) {
        val current = eqState.value
        val mutable = current.bandLevelsMb.toMutableList()
        if (bandIndex in mutable.indices) {
            mutable[bandIndex] = levelMb.coerceIn(current.minLevelMb, current.maxLevelMb)
            saveAndApplyEq(
                current.copy(
                    enabled = true,
                    activePresetId = "custom",
                    bandLevelsMb = mutable
                )
            )
        }
    }

    fun setBassBoost(strength: Int) {
        saveAndApplyEq(
            eqState.value.copy(
                enabled = true,
                activePresetId = "custom",
                bassBoostStrength = strength.coerceIn(0, 1000)
            )
        )
    }

    fun setVirtualizer(strength: Int) {
        saveAndApplyEq(
            eqState.value.copy(
                enabled = true,
                activePresetId = "custom",
                virtualizerStrength = strength.coerceIn(0, 1000)
            )
        )
    }

    fun setBalance(balance: Float) {
        saveAndApplyEq(
            eqState.value.copy(balance = balance.coerceIn(-1f, 1f))
        )
    }

    fun resetEqualizer() {
        val current = eqState.value
        capturePreviousEqSnapshot(current)
        val zeroBands = List(current.bandLevelsMb.size) { 0 }
        saveAndApplyEq(
            current.copy(
                activePresetId = "flat",
                bandLevelsMb = zeroBands,
                bassBoostStrength = 0,
                virtualizerStrength = 0,
                balance = 0f
            )
        )
    }

    private fun capturePreviousEqSnapshot(snapshot: EqualizerState) {
        previousEqSnapshot = snapshot.copy(bandLevelsMb = snapshot.bandLevelsMb.toList())
        _canRestorePreviousEq.value = true
    }

    fun restorePreviousEqualizer(): Boolean {
        val snap = previousEqSnapshot ?: return false
        val current = eqState.value
        previousEqSnapshot = current.copy(bandLevelsMb = current.bandLevelsMb.toList())
        _canRestorePreviousEq.value = true
        saveAndApplyEq(
            current.copy(
                enabled = snap.enabled,
                activePresetId = snap.activePresetId,
                bandLevelsMb = snap.bandLevelsMb.take(current.bandLevelsMb.size).let { list ->
                    if (list.size == current.bandLevelsMb.size) list
                    else List(current.bandLevelsMb.size) { idx -> list.getOrElse(idx) { 0 } }
                },
                bassBoostStrength = snap.bassBoostStrength,
                virtualizerStrength = snap.virtualizerStrength,
                balance = snap.balance
            )
        )
        return true
    }

    fun saveCustomEqPreset(name: String) {
        val clean = AuroraPresets.sanitizeCustomPresetName(name)
        if (clean.isEmpty()) return
        val current = eqState.value
        val preset = EqualizerPreset(
            id = "custom_${System.currentTimeMillis()}",
            name = clean,
            bandOffsetsMb = current.bandLevelsMb.toList(),
            bassBoost = current.bassBoostStrength,
            virtualizer = current.virtualizerStrength
        )
        saveAndApplyEq(current.copy(activePresetId = preset.id))
        viewModelScope.launch {
            preferences.saveCustomEqPreset(preset)
        }
    }

    fun renameCustomEqPreset(presetId: String, newName: String) {
        val clean = AuroraPresets.sanitizeCustomPresetName(newName)
        if (clean.isEmpty()) return
        viewModelScope.launch {
            preferences.renameCustomEqPreset(presetId, clean)
        }
    }

    fun deleteCustomEqPreset(presetId: String) {
        if (eqState.value.activePresetId == presetId) {
            saveAndApplyEq(eqState.value.copy(activePresetId = "custom"))
        }
        viewModelScope.launch {
            preferences.deleteCustomEqPreset(presetId)
        }
    }

    // --- Phase 6.4: Offline Lyrics Actions ---
    fun ensureLyricsLoaded(track: Track?, force: Boolean = false) {
        if (track == null) {
            lyricsLoadJob?.cancel()
            lastLyricsRequestKey = null
            _lyricsLoading.value = false
            _currentLyrics.value = LyricsDocument.empty()
            return
        }
        val manualUri = prefs.value.manualLyricsUris[track.contentUri]
        val requestKey = "${track.contentUri}|${manualUri.orEmpty()}"
        if (!force && lastLyricsRequestKey == requestKey && !_lyricsLoading.value) {
            return
        }
        lastLyricsRequestKey = requestKey
        if (!force) {
            lyricsRepository.peekCachedLyrics(track.contentUri, manualUri)?.let { cached ->
                _lyricsLoading.value = false
                _currentLyrics.value = cached
                return
            }
        }
        lyricsLoadJob?.cancel()
        _lyricsLoading.value = true
        lyricsLoadJob = viewModelScope.launch {
            val loaded = lyricsRepository.loadLyricsForTrack(track, manualUri)
            if (lastLyricsRequestKey == requestKey) {
                _currentLyrics.value = loaded
                _lyricsLoading.value = false
            }
        }
    }

    fun attachManualLyricsForTrack(trackUri: String, lrcUri: String) {
        lyricsRepository.invalidateTrack(trackUri)
        viewModelScope.launch {
            preferences.setManualLyricsUri(trackUri, lrcUri)
            val currentTrack = playbackState.value.currentTrack
            if (currentTrack?.contentUri == trackUri) {
                val requestKey = "$trackUri|$lrcUri"
                lastLyricsRequestKey = requestKey
                _lyricsLoading.value = true
                val loaded = lyricsRepository.loadLyricsForTrack(currentTrack, lrcUri)
                if (lastLyricsRequestKey == requestKey) {
                    _currentLyrics.value = loaded
                    _lyricsLoading.value = false
                }
            }
        }
    }

    fun removeManualLyricsForTrack(trackUri: String) {
        lyricsRepository.invalidateTrack(trackUri)
        viewModelScope.launch {
            preferences.removeManualLyricsUri(trackUri)
            val currentTrack = playbackState.value.currentTrack
            if (currentTrack?.contentUri == trackUri) {
                val requestKey = "$trackUri|"
                lastLyricsRequestKey = requestKey
                _lyricsLoading.value = true
                val loaded = lyricsRepository.loadLyricsForTrack(currentTrack, null)
                if (lastLyricsRequestKey == requestKey) {
                    _currentLyrics.value = loaded
                    _lyricsLoading.value = false
                }
            }
        }
    }

    fun setLyricsTextScale(scale: Float) {
        viewModelScope.launch {
            preferences.setLyricsTextScale(scale)
        }
    }

    // --- Phase 6.4: Listening Stats Actions ---
    fun setStatsPeriod(period: StatsPeriod) {
        _statsPeriod.value = period
    }

    suspend fun getTrackStats(trackUri: String): TrackStatsEntity? {
        return repository.getTrackStats(trackUri)
    }

    fun setUiBrightness(brightness: Float) {
        viewModelScope.launch { preferences.setUiBrightness(brightness) }
    }

    fun clearArtworkCache() {
        artworkCache.clearAll()
        refreshMemoryTelemetry()
    }

    fun optimizeMemoryNow() {
        artworkCache.clearAll()
        playback.disconnectIfIdle()
        viewModelScope.launch(Dispatchers.IO) {
            AuroraDatabase.getInstance(app).shrinkMemory()
            _memoryTelemetry.value = memoryMonitor.captureTelemetry(gamingConfig.value.profile)
        }
    }

    fun evictTrackArtwork(track: Track) {
        artworkCache.evictTrack(track.contentUri, track.artworkUri)
        refreshMemoryTelemetry()
    }

    private fun saveAndApplyEq(updated: com.example.domain.model.EqualizerState) {
        val isExtreme = gamingConfig.value.profile == GamingProfile.EXTREME
        eqManager.applyConfig(
            if (isExtreme) updated.copy(enabled = false) else updated
        )
        playback.syncBalance(if (isExtreme) 0f else updated.balance)
        viewModelScope.launch {
            preferences.saveEqualizer(
                enabled = updated.enabled,
                presetId = updated.activePresetId,
                bandsMb = updated.bandLevelsMb,
                bassStrength = updated.bassBoostStrength,
                virtualizerStrength = updated.virtualizerStrength,
                balance = updated.balance
            )
        }
    }

    fun refreshMemoryTelemetry() {
        viewModelScope.launch(Dispatchers.Default) {
            _memoryTelemetry.value = memoryMonitor.captureTelemetry(gamingConfig.value.profile)
        }
    }

    fun getAvailablePresets(): List<EqualizerPreset> =
        AuroraPresets.all + prefs.value.customEqPresets
}
