package com.example.data.repository

import com.example.data.local.AuroraDao
import com.example.data.local.VideoCollectionEntity
import com.example.data.local.VideoCollectionItemEntity
import com.example.data.local.VideoHistoryEntity
import com.example.domain.model.VideoCollection
import com.example.domain.model.VideoHistoryEntry
import com.example.domain.model.VideoItem
import com.example.domain.repository.VideoRepository
import com.example.library.VideoMediaScanner
import com.example.performance.GamingModeController
import com.example.preferences.AuroraPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class VideoRepositoryImpl(
    private val scanner: VideoMediaScanner,
    private val dao: AuroraDao,
    private val preferences: AuroraPreferences,
    private val gamingModeController: GamingModeController? = null
) : VideoRepository {

    private val scanMutex = Mutex()
    private val _scannedVideos = MutableStateFlow<List<VideoItem>>(emptyList())
    private val _isScanning = MutableStateFlow(false)
    override val isScanning: Flow<Boolean> = _isScanning.asStateFlow()

    override val history: Flow<List<VideoHistoryEntry>> = dao.observeVideoHistory()
        .map { list ->
            list.map {
                VideoHistoryEntry(
                    videoUri = it.videoUri,
                    title = it.title,
                    positionMs = it.positionMs,
                    durationMs = it.durationMs,
                    lastPlayedAtMs = it.lastPlayedAtMs,
                    isFavorite = it.isFavorite,
                    isCompleted = it.isCompleted
                )
            }
        }

    override val videos: Flow<List<VideoItem>> = combine(
        _scannedVideos,
        dao.observeVideoHistory()
    ) { scanned, histList ->
        val histMap = histList.associateBy { it.videoUri }
        scanned.map { item ->
            val h = histMap[item.contentUri]
            if (h != null) {
                item.copy(
                    lastPositionMs = h.positionMs,
                    isFavorite = h.isFavorite,
                    isCompleted = h.isCompleted,
                    lastPlayedAtMs = h.lastPlayedAtMs
                )
            } else {
                item
            }
        }
    }

    override val favoriteVideoUris: Flow<Set<String>> = dao.observeFavoriteVideos()
        .map { list -> list.map { it.videoUri }.toSet() }

    override val videoCollections: Flow<List<VideoCollection>> = combine(
        dao.observeVideoCollections(),
        dao.observeAllVideoCollectionItems(),
        videos
    ) { cols, refs, allVideos ->
        val byUri = allVideos.associateBy { it.contentUri }
        val refsByCol = refs.groupBy { it.collectionId }
        cols.map { col ->
            val resolved = refsByCol[col.id].orEmpty()
                .sortedBy { it.sortOrder }
                .mapNotNull { byUri[it.videoUri] }
            VideoCollection(
                id = col.id,
                name = col.name,
                createdAtMs = col.createdAtMs,
                videos = resolved
            )
        }
    }

    override suspend fun scanVideos(incremental: Boolean) {
        if (incremental &&
            gamingModeController?.config?.value?.allowBackgroundScan == false &&
            _scannedVideos.value.isNotEmpty()
        ) {
            return
        }
        scanMutex.withLock {
            _isScanning.value = true
            try {
                val safSet = preferences.getSnapshot().videoSafFolderUris
                val scanned = scanner.scanAllVideos(
                    safFolderUris = safSet,
                    existingVideos = _scannedVideos.value,
                    incrementalOnly = incremental
                )
                _scannedVideos.value = scanned
                preferences.setLastVideoScanTimestamp(System.currentTimeMillis())
            } finally {
                _isScanning.value = false
            }
        }
    }

    override suspend fun getHistoryForVideo(videoUri: String): VideoHistoryEntry? =
        withContext(Dispatchers.IO) {
            dao.getVideoHistory(videoUri)?.let {
                VideoHistoryEntry(
                    videoUri = it.videoUri,
                    title = it.title,
                    positionMs = it.positionMs,
                    durationMs = it.durationMs,
                    lastPlayedAtMs = it.lastPlayedAtMs,
                    isFavorite = it.isFavorite,
                    isCompleted = it.isCompleted
                )
            }
        }

    override suspend fun saveVideoProgress(
        videoUri: String,
        title: String,
        positionMs: Long,
        durationMs: Long,
        isCompleted: Boolean
    ) = withContext(Dispatchers.IO) {
        val current = dao.getVideoHistory(videoUri)
        val safePos = if (isCompleted) durationMs.coerceAtLeast(0L) else positionMs.coerceAtLeast(0L)
        val effectiveDur = durationMs.coerceAtLeast(current?.durationMs ?: 0L)
        dao.upsertVideoHistory(
            VideoHistoryEntity(
                videoUri = videoUri,
                title = title.ifBlank { current?.title ?: "Vídeo" },
                positionMs = safePos,
                durationMs = effectiveDur,
                lastPlayedAtMs = System.currentTimeMillis(),
                isFavorite = current?.isFavorite ?: false,
                isCompleted = isCompleted
            )
        )
    }

    override suspend fun forgetVideoProgress(videoUri: String) = withContext(Dispatchers.IO) {
        dao.clearVideoResumeProgress(videoUri)
    }

    override suspend fun clearVideoHistory() = withContext(Dispatchers.IO) {
        dao.clearAllVideoWatchHistory()
    }

    override suspend fun toggleFavoriteVideo(videoUri: String, title: String) = withContext(Dispatchers.IO) {
        val current = dao.getVideoHistory(videoUri)
        dao.upsertVideoHistory(
            VideoHistoryEntity(
                videoUri = videoUri,
                title = title.ifBlank { current?.title ?: "Vídeo" },
                positionMs = current?.positionMs ?: 0L,
                durationMs = current?.durationMs ?: 0L,
                lastPlayedAtMs = current?.lastPlayedAtMs ?: 0L,
                isFavorite = !(current?.isFavorite ?: false),
                isCompleted = current?.isCompleted ?: false
            )
        )
    }

    override suspend fun removeDeletedVideo(videoUri: String) = withContext(Dispatchers.IO) {
        _scannedVideos.value = _scannedVideos.value.filterNot { it.contentUri == videoUri }
        dao.deleteVideoHistory(videoUri)
    }

    override suspend fun createVideoCollection(name: String): Long = withContext(Dispatchers.IO) {
        dao.insertVideoCollection(VideoCollectionEntity(name = name.trim().ifBlank { "Nueva colección" }))
    }

    override suspend fun renameVideoCollection(collectionId: Long, newName: String) =
        withContext(Dispatchers.IO) {
            dao.renameVideoCollection(collectionId, newName.trim().ifBlank { "Colección" })
        }

    override suspend fun deleteVideoCollection(collectionId: Long) = withContext(Dispatchers.IO) {
        dao.clearVideoCollectionItems(collectionId)
        dao.deleteVideoCollection(collectionId)
    }

    override suspend fun addVideoToCollection(collectionId: Long, videoUri: String) =
        withContext(Dispatchers.IO) {
            val nextOrder = dao.getMaxVideoCollectionSortOrder(collectionId) + 1
            dao.insertVideoCollectionItem(
                VideoCollectionItemEntity(
                    collectionId = collectionId,
                    videoUri = videoUri,
                    sortOrder = nextOrder
                )
            )
        }

    override suspend fun addVideosToCollection(collectionId: Long, videoUris: Collection<String>) =
        withContext(Dispatchers.IO) {
            if (videoUris.isEmpty()) return@withContext
            var nextOrder = dao.getMaxVideoCollectionSortOrder(collectionId) + 1
            val refs = videoUris.distinct().map { uri ->
                VideoCollectionItemEntity(
                    collectionId = collectionId,
                    videoUri = uri,
                    sortOrder = nextOrder++
                )
            }
            dao.insertVideoCollectionItems(refs)
        }

    override suspend fun removeVideoFromCollection(collectionId: Long, videoUri: String) =
        withContext(Dispatchers.IO) {
            dao.removeVideoFromCollection(collectionId, videoUri)
        }

    override suspend fun reorderVideoCollectionItem(collectionId: Long, fromIndex: Int, toIndex: Int) =
        withContext(Dispatchers.IO) {
            val refs = dao.observeAllVideoCollectionItems().first()
                .filter { it.collectionId == collectionId }
                .sortedBy { it.sortOrder }
                .toMutableList()
            if (fromIndex !in refs.indices || toIndex !in refs.indices || fromIndex == toIndex) {
                return@withContext
            }
            val moved = refs.removeAt(fromIndex)
            refs.add(toIndex, moved)
            val reindexed = refs.mapIndexed { idx, ref -> ref.copy(sortOrder = idx) }
            dao.replaceVideoCollectionOrder(collectionId, reindexed)
        }
}
