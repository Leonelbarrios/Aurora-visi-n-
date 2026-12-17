package com.example.data.repository

import android.util.Log
import androidx.annotation.VisibleForTesting
import com.example.core.SafPermissionHelper
import com.example.data.local.AuroraDao
import com.example.data.local.VideoCollectionEntity
import com.example.data.local.VideoHistoryEntity
import com.example.domain.model.VideoCollection
import com.example.domain.model.VideoHistoryEntry
import com.example.domain.model.VideoItem
import com.example.domain.repository.SafFolderAccessStatus
import com.example.domain.repository.VideoQueueSessionData
import com.example.domain.repository.VideoRepository
import com.example.library.VideoMediaScanner
import com.example.performance.GamingModeController
import com.example.preferences.AuroraPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class VideoRepositoryImpl(
    private val scanner: VideoMediaScanner,
    private val dao: AuroraDao,
    private val preferences: AuroraPreferences,
    private val gamingModeController: GamingModeController? = null,
    internal val sessionStore: VideoQueueSessionStore = VideoQueueSessionStore(scanner.appContext),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : VideoRepository {

    private val scanMutex = Mutex()
    private val migrationMutex = Mutex()
    private val repoScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val _scannedVideos = MutableStateFlow<List<VideoItem>>(emptyList())
    private val _isScanning = MutableStateFlow(false)
    private val _revokedVideoSafFolders = MutableStateFlow<List<SafFolderAccessStatus>>(emptyList())
    private val cachedHistoryByUri = ConcurrentHashMap<String, VideoHistoryEntry>()
    private val queueSessionsLock = Any()
    private val queueSessions = object : LinkedHashMap<String, VideoQueueSessionData>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, VideoQueueSessionData>?): Boolean {
            if (size <= MAX_IN_MEMORY_SESSIONS) return false
            val id = eldest?.key ?: return false
            return (activeConsumerCounts[id] ?: 0) <= 0
        }
    }
    private val activeConsumerCounts = ConcurrentHashMap<String, Int>()
    private val queuePersistJobs = ConcurrentHashMap<String, Job>()

    @Volatile
    private var legacySessionsMigrated = false

    override val isScanning: Flow<Boolean> = _isScanning.asStateFlow()
    override val revokedVideoSafFolders: Flow<List<SafFolderAccessStatus>> = _revokedVideoSafFolders.asStateFlow()

    override val history: Flow<List<VideoHistoryEntry>> = dao.observeVideoHistory()
        .distinctUntilChanged()
        .map { list ->
            list.map { entity ->
                VideoHistoryEntry(
                    videoUri = entity.videoUri,
                    title = entity.title,
                    positionMs = entity.positionMs,
                    durationMs = entity.durationMs,
                    lastPlayedAtMs = entity.lastPlayedAtMs,
                    isFavorite = entity.isFavorite,
                    isCompleted = entity.isCompleted
                ).also { entry ->
                    cachedHistoryByUri[entity.videoUri] = entry
                }
            }
        }

    override val videos: Flow<List<VideoItem>> = combine(
        _scannedVideos,
        dao.observeVideoHistory().distinctUntilChanged()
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
        .distinctUntilChanged()

    override val videoCollections: Flow<List<VideoCollection>> = combine(
        dao.observeVideoCollections().distinctUntilChanged(),
        dao.observeAllVideoCollectionItems().distinctUntilChanged(),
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
                refreshRevokedSafFolders(safSet)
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

    override suspend fun validateVideoSafAccess() {
        withContext(ioDispatcher) {
            val safSet = preferences.getSnapshot().videoSafFolderUris
            refreshRevokedSafFolders(safSet)
        }
    }

    private fun refreshRevokedSafFolders(safSet: Set<String>) {
        if (safSet.isEmpty()) {
            _revokedVideoSafFolders.value = emptyList()
            return
        }
        val statuses = SafPermissionHelper.inspectSafFoldersAccess(scanner.appContext, safSet)
        _revokedVideoSafFolders.value = statuses.filter { !it.isAccessible }
    }

    override fun getCachedHistoryForVideo(videoUri: String): VideoHistoryEntry? =
        cachedHistoryByUri[videoUri]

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
                ).also { entry ->
                    cachedHistoryByUri[videoUri] = entry
                }
            } ?: run {
                cachedHistoryByUri.remove(videoUri)
                null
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
        val now = System.currentTimeMillis()
        val entity = VideoHistoryEntity(
            videoUri = videoUri,
            title = title.ifBlank { current?.title ?: "Vídeo" },
            positionMs = safePos,
            durationMs = effectiveDur,
            lastPlayedAtMs = now,
            isFavorite = current?.isFavorite ?: false,
            isCompleted = isCompleted
        )
        dao.upsertVideoHistory(entity)
        cachedHistoryByUri[videoUri] = VideoHistoryEntry(
            videoUri = entity.videoUri,
            title = entity.title,
            positionMs = entity.positionMs,
            durationMs = entity.durationMs,
            lastPlayedAtMs = entity.lastPlayedAtMs,
            isFavorite = entity.isFavorite,
            isCompleted = entity.isCompleted
        )
    }

    override suspend fun forgetVideoProgress(videoUri: String) {
        withContext(Dispatchers.IO) {
            dao.clearVideoResumeProgress(videoUri)
            cachedHistoryByUri[videoUri]?.let { prev ->
                cachedHistoryByUri[videoUri] = prev.copy(positionMs = 0L, isCompleted = false)
            }
        }
    }

    override suspend fun clearVideoHistory() = withContext(Dispatchers.IO) {
        dao.clearAllVideoWatchHistory()
        cachedHistoryByUri.replaceAll { _, prev ->
            prev.copy(positionMs = 0L, lastPlayedAtMs = 0L, isCompleted = false)
        }
    }

    override suspend fun toggleFavoriteVideo(videoUri: String, title: String) = withContext(Dispatchers.IO) {
        val current = dao.getVideoHistory(videoUri)
        val entity = VideoHistoryEntity(
            videoUri = videoUri,
            title = title.ifBlank { current?.title ?: "Vídeo" },
            positionMs = current?.positionMs ?: 0L,
            durationMs = current?.durationMs ?: 0L,
            lastPlayedAtMs = current?.lastPlayedAtMs ?: 0L,
            isFavorite = !(current?.isFavorite ?: false),
            isCompleted = current?.isCompleted ?: false
        )
        dao.upsertVideoHistory(entity)
        cachedHistoryByUri[videoUri] = VideoHistoryEntry(
            videoUri = entity.videoUri,
            title = entity.title,
            positionMs = entity.positionMs,
            durationMs = entity.durationMs,
            lastPlayedAtMs = entity.lastPlayedAtMs,
            isFavorite = entity.isFavorite,
            isCompleted = entity.isCompleted
        )
    }

    override suspend fun removeDeletedVideo(videoUri: String) = withContext(Dispatchers.IO) {
        _scannedVideos.value = _scannedVideos.value.filterNot { it.contentUri == videoUri }
        cachedHistoryByUri.remove(videoUri)
        dao.deleteVideoRecords(videoUri)
    }

    override suspend fun createVideoCollection(name: String): Long = withContext(Dispatchers.IO) {
        dao.insertVideoCollection(VideoCollectionEntity(name = name.trim().ifBlank { "Nueva colección" }))
    }

    override suspend fun renameVideoCollection(collectionId: Long, newName: String) =
        withContext(Dispatchers.IO) {
            dao.renameVideoCollection(collectionId, newName.trim().ifBlank { "Colección" })
        }

    override suspend fun deleteVideoCollection(collectionId: Long) = withContext(Dispatchers.IO) {
        dao.deleteVideoCollectionAtomic(collectionId)
    }

    override suspend fun addVideoToCollection(collectionId: Long, videoUri: String) =
        withContext(Dispatchers.IO) {
            dao.addVideosToCollectionSafely(collectionId, listOf(videoUri))
        }

    override suspend fun addVideosToCollection(collectionId: Long, videoUris: Collection<String>) =
        withContext(Dispatchers.IO) {
            dao.addVideosToCollectionSafely(collectionId, videoUris)
        }

    override suspend fun removeVideoFromCollection(collectionId: Long, videoUri: String) =
        withContext(Dispatchers.IO) {
            dao.removeVideoFromCollection(collectionId, videoUri)
        }

    override suspend fun reorderVideoCollectionItem(collectionId: Long, fromIndex: Int, toIndex: Int) =
        withContext(Dispatchers.IO) {
            val refs = dao.getVideoCollectionItems(collectionId).toMutableList()
            if (fromIndex !in refs.indices || toIndex !in refs.indices || fromIndex == toIndex) {
                return@withContext
            }
            val moved = refs.removeAt(fromIndex)
            refs.add(toIndex, moved)
            val reindexed = refs.mapIndexed { idx, ref -> ref.copy(sortOrder = idx) }
            dao.replaceVideoCollectionOrder(collectionId, reindexed)
        }

    override fun registerPlaybackQueue(queueUris: List<String>, startIndex: Int): String {
        val cleanUris = queueUris.asSequence().filter { it.isNotBlank() }.toList()
        if (cleanUris.isEmpty()) return ""
        val clampedIdx = startIndex.coerceIn(0, cleanUris.lastIndex)
        val sessionId = UUID.randomUUID().toString()
        val session = VideoQueueSessionData(
            sessionId = sessionId,
            queueUris = cleanUris,
            initialIndex = clampedIdx,
            currentIndex = clampedIdx,
            activeVideoUri = cleanUris[clampedIdx]
        )
        synchronized(queueSessionsLock) {
            queueSessions[sessionId] = session
        }
        val job = repoScope.launch {
            runCatching {
                migrateLegacySessionsIfNeeded()
                sessionStore.writeSession(
                    session = session,
                    activeSessionIdsProvider = {
                        synchronized(queueSessionsLock) { activeConsumerCounts.keys.toSet() }
                    }
                )
            }
        }
        queuePersistJobs[sessionId] = job
        job.invokeOnCompletion {
            queuePersistJobs.remove(sessionId, job)
        }
        return sessionId
    }

    override suspend fun registerPlaybackQueueDurable(
        queueUris: List<String>,
        startIndex: Int,
        activeVideoUri: String?,
        positionMs: Long
    ): Result<String> = withContext(ioDispatcher) {
        runCatching {
            val cleanUris = queueUris.asSequence().filter { it.isNotBlank() }.toList()
            if (cleanUris.isEmpty()) {
                throw IllegalArgumentException("Playback queue cannot be empty")
            }
            val clampedIdx = startIndex.coerceIn(0, cleanUris.lastIndex)
            val resolvedUri = activeVideoUri?.takeIf { it.isNotBlank() } ?: cleanUris[clampedIdx]
            val sessionId = UUID.randomUUID().toString()
            val session = VideoQueueSessionData(
                sessionId = sessionId,
                queueUris = cleanUris,
                initialIndex = clampedIdx,
                currentIndex = clampedIdx,
                activeVideoUri = resolvedUri,
                positionMs = positionMs.coerceAtLeast(0L)
            )
            migrateLegacySessionsIfNeeded()
            sessionStore.writeSession(
                session = session,
                activeSessionIdsProvider = {
                    synchronized(queueSessionsLock) { activeConsumerCounts.keys.toSet() }
                }
            )
            synchronized(queueSessionsLock) {
                queueSessions[sessionId] = session
            }
            sessionId
        }
    }

    override suspend fun resolvePlaybackQueue(sessionId: String): List<String> {
        return resolvePlaybackQueueSession(sessionId)?.queueUris.orEmpty()
    }

    override suspend fun resolvePlaybackQueueSession(sessionId: String): VideoQueueSessionData? {
        if (sessionId.isBlank()) return null
        queuePersistJobs[sessionId]?.join()
        synchronized(queueSessionsLock) {
            queueSessions[sessionId]
        }?.let { return it }

        val persisted = withContext(ioDispatcher) {
            migrateLegacySessionsIfNeeded()
            sessionStore.readSession(sessionId)
        }
        if (persisted != null) {
            synchronized(queueSessionsLock) {
                queueSessions[sessionId] = persisted
            }
        }
        return persisted
    }

    override suspend fun updatePlaybackQueuePosition(
        sessionId: String,
        currentIndex: Int,
        activeVideoUri: String?,
        positionMs: Long
    ): Result<Unit> = withContext(ioDispatcher) {
        if (sessionId.isBlank()) {
            return@withContext Result.failure(
                IllegalArgumentException("Cannot update progress for blank queue sessionId")
            )
        }
        queuePersistJobs[sessionId]?.join()
        try {
            val persisted = sessionStore.updateSessionProgress(
                sessionId = sessionId,
                currentIndex = currentIndex,
                activeVideoUri = activeVideoUri,
                positionMs = positionMs
            ) ?: return@withContext Result.failure(
                IllegalStateException("Queue session $sessionId not found or unreadable on disk")
            )
            synchronized(queueSessionsLock) {
                queueSessions[sessionId] = persisted
            }
            Result.success(Unit)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Log.e(
                "VideoRepositoryImpl",
                "Failed to persist queue progress for session=$sessionId index=$currentIndex posMs=$positionMs uri=$activeVideoUri",
                t
            )
            Result.failure(t)
        }
    }

    override fun acquirePlaybackQueueSession(sessionId: String) {
        if (sessionId.isBlank()) return
        synchronized(queueSessionsLock) {
            activeConsumerCounts[sessionId] = (activeConsumerCounts[sessionId] ?: 0) + 1
        }
    }

    override suspend fun releasePlaybackQueueSession(sessionId: String, deleteIfUnused: Boolean) {
        if (sessionId.isBlank()) return
        queuePersistJobs[sessionId]?.join()
        val shouldDelete = synchronized(queueSessionsLock) {
            val current = activeConsumerCounts[sessionId] ?: 0
            val next = (current - 1).coerceAtLeast(0)
            if (next <= 0) {
                activeConsumerCounts.remove(sessionId)
                if (deleteIfUnused) {
                    queueSessions.remove(sessionId)
                    true
                } else {
                    false
                }
            } else {
                activeConsumerCounts[sessionId] = next
                false
            }
        }
        if (shouldDelete) {
            withContext(ioDispatcher) {
                sessionStore.deleteSession(sessionId)
            }
        }
    }

    override suspend fun clearPlaybackQueue(sessionId: String) {
        if (sessionId.isBlank()) return
        queuePersistJobs[sessionId]?.join()
        val canDelete = synchronized(queueSessionsLock) {
            val consumers = activeConsumerCounts[sessionId] ?: 0
            if (consumers > 0) {
                false
            } else {
                queueSessions.remove(sessionId)
                true
            }
        }
        if (canDelete) {
            withContext(ioDispatcher) {
                sessionStore.deleteSession(sessionId)
            }
        }
    }

    private suspend fun migrateLegacySessionsIfNeeded() {
        if (legacySessionsMigrated) return
        migrationMutex.withLock {
            if (legacySessionsMigrated) return@withLock
            val legacy = runCatching { preferences.readLegacyVideoQueueSessions() }.getOrDefault(emptyList())
            if (legacy.isNotEmpty()) {
                val converted = legacy.map { (id, uris) ->
                    VideoQueueSessionData(
                        sessionId = id,
                        queueUris = uris,
                        initialIndex = 0,
                        currentIndex = 0,
                        activeVideoUri = uris.firstOrNull()
                    )
                }
                sessionStore.writeSessionsIfAbsent(converted)
                val allWritten = converted.all { sessionStore.readSession(it.sessionId) != null }
                if (allWritten) {
                    preferences.clearLegacyVideoQueueSessions()
                }
            }
            legacySessionsMigrated = true
        }
    }

    @VisibleForTesting
    internal suspend fun evictInMemoryQueueSessionsAfterFlushForTest() {
        val jobs = queuePersistJobs.values.toList()
        jobs.forEach { it.join() }
        synchronized(queueSessionsLock) {
            queueSessions.clear()
        }
    }

    @VisibleForTesting
    internal fun evictInMemoryQueueCacheOnlyForTest() {
        synchronized(queueSessionsLock) {
            queueSessions.clear()
        }
    }

    @VisibleForTesting
    internal fun resetLegacyMigrationFlagForTest() {
        legacySessionsMigrated = false
    }

    companion object {
        private const val MAX_IN_MEMORY_SESSIONS = 4
    }
}
