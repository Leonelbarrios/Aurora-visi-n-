package com.example.data.repository

import com.example.data.local.AuroraDao
import com.example.data.local.ListeningEventEntity
import com.example.data.local.PlaylistEntity
import com.example.data.local.TrackStatsEntity
import com.example.domain.model.Playlist
import com.example.domain.model.Track
import com.example.domain.repository.MusicRepository
import com.example.library.MediaStoreScanner
import com.example.performance.GamingModeController
import com.example.preferences.AuroraPreferences
import com.example.stats.ListeningDelta
import com.example.stats.MusicStatsAggregator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class MusicRepositoryImpl(
    private val scanner: MediaStoreScanner,
    private val dao: AuroraDao,
    private val preferences: AuroraPreferences,
    private val gamingModeController: GamingModeController
) : MusicRepository {

    private val scanMutex = Mutex()
    private val _tracks = MutableStateFlow<List<Track>>(emptyList())
    override val tracks: Flow<List<Track>> = _tracks.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    override val isScanning: Flow<Boolean> = _isScanning.asStateFlow()

    override val favoriteUris: Flow<Set<String>> = dao.observeFavorites()
        .map { list -> list.map { it.trackUri }.toSet() }

    override val recentlyPlayed: Flow<List<Track>> = combine(
        dao.observeRecentlyPlayed(),
        _tracks
    ) { stats, allTracks ->
        val byUri = allTracks.associateBy { it.contentUri }
        stats.mapNotNull { byUri[it.trackUri] }
    }

    override val allTrackStats: Flow<List<TrackStatsEntity>> = dao.observeAllTrackStats()

    override val listeningEvents: Flow<List<ListeningEventEntity>> = dao.observeAllListeningEvents()

    override val playlists: Flow<List<Playlist>> = combine(
        dao.observePlaylists(),
        dao.observeAllPlaylistRefs(),
        _tracks
    ) { entities, refs, allTracks ->
        val byUri = allTracks.associateBy { it.contentUri }
        val refsByPlaylist = refs.groupBy { it.playlistId }
        entities.map { entity ->
            val playlistTracks = refsByPlaylist[entity.id].orEmpty()
                .sortedBy { it.sortOrder }
                .mapNotNull { byUri[it.trackUri] }
            Playlist(
                id = entity.id,
                name = entity.name,
                createdAtMs = entity.createdAtMs,
                tracks = playlistTracks
            )
        }
    }

    override suspend fun scanLibrary(incremental: Boolean) {
        if (incremental &&
            !gamingModeController.config.value.allowBackgroundScan &&
            _tracks.value.isNotEmpty()
        ) {
            return
        }
        scanMutex.withLock {
            _isScanning.value = true
            try {
                val safUris = preferences.getSnapshot().safFolderUris
                val scanned = scanner.scanAllTracks(
                    safFolderUris = safUris,
                    existingTracks = _tracks.value,
                    incrementalOnly = incremental
                )
                _tracks.value = scanned
                preferences.setLastScanTimestamp(System.currentTimeMillis())
            } finally {
                _isScanning.value = false
            }
        }
    }

    override suspend fun toggleFavorite(trackUri: String) = withContext(Dispatchers.IO) {
        val current = dao.getStatsForTrack(trackUri)
        if (current == null) {
            dao.upsertTrackStats(
                TrackStatsEntity(
                    trackUri = trackUri,
                    isFavorite = true,
                    playCount = 0,
                    lastPlayedAtMs = 0L
                )
            )
        } else {
            dao.upsertTrackStats(current.copy(isFavorite = !current.isFavorite))
        }
    }

    override suspend fun recordTrackPlayed(track: Track) = withContext(Dispatchers.IO) {
        val current = dao.getStatsForTrack(track.contentUri)
        val now = System.currentTimeMillis()
        if (current == null) {
            dao.upsertTrackStats(
                TrackStatsEntity(
                    trackUri = track.contentUri,
                    isFavorite = false,
                    playCount = 1,
                    lastPlayedAtMs = now
                )
            )
        } else {
            dao.upsertTrackStats(
                current.copy(
                    playCount = current.playCount + 1,
                    lastPlayedAtMs = now
                )
            )
        }
    }

    override suspend fun recordListeningDelta(delta: ListeningDelta) = withContext(Dispatchers.IO) {
        if (!delta.isMeaningful) return@withContext
        val dayEpoch = MusicStatsAggregator.dayEpochForTimestamp(delta.timestampMs)
        dao.applyListeningDelta(
            trackUri = delta.trackUri,
            timestampMs = delta.timestampMs,
            dayEpoch = dayEpoch,
            listenedMs = delta.listenedMs,
            isStarted = delta.isStarted,
            isCompleted = delta.isCompleted,
            isPartial = delta.isPartial
        )
    }

    override suspend fun getTrackStats(trackUri: String): TrackStatsEntity? = withContext(Dispatchers.IO) {
        dao.getStatsForTrack(trackUri)
    }

    override suspend fun createPlaylist(name: String): Long = withContext(Dispatchers.IO) {
        val trimmed = name.trim().ifBlank { "Nueva lista" }
        dao.insertPlaylist(PlaylistEntity(name = trimmed))
    }

    override suspend fun renamePlaylist(playlistId: Long, newName: String) = withContext(Dispatchers.IO) {
        val trimmed = newName.trim()
        if (trimmed.isNotBlank()) {
            dao.renamePlaylist(playlistId, trimmed)
        }
    }

    override suspend fun deletePlaylist(playlistId: Long) = withContext(Dispatchers.IO) {
        dao.deletePlaylistAtomic(playlistId)
    }

    override suspend fun addTrackToPlaylist(playlistId: Long, trackUri: String) = withContext(Dispatchers.IO) {
        dao.addTrackToPlaylistSafely(playlistId, trackUri)
    }

    override suspend fun removeTrackFromPlaylist(playlistId: Long, trackUri: String) = withContext(Dispatchers.IO) {
        dao.removeTrackFromPlaylist(playlistId, trackUri)
    }

    override suspend fun reorderPlaylistTrack(playlistId: Long, fromIndex: Int, toIndex: Int) =
        withContext(Dispatchers.IO) {
            val refs = dao.getPlaylistRefs(playlistId).toMutableList()
            if (fromIndex !in refs.indices || toIndex !in refs.indices || fromIndex == toIndex) {
                return@withContext
            }
            val item = refs.removeAt(fromIndex)
            refs.add(toIndex, item)
            val reindexed = refs.mapIndexed { idx, ref -> ref.copy(sortOrder = idx) }
            dao.replacePlaylistOrder(playlistId, reindexed)
        }
}
