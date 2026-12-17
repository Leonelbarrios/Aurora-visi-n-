package com.example.domain.repository

import com.example.domain.model.VideoCollection
import com.example.domain.model.VideoHistoryEntry
import com.example.domain.model.VideoItem
import kotlinx.coroutines.flow.Flow

data class VideoQueueSessionData(
    val sessionId: String,
    val queueUris: List<String>,
    val initialIndex: Int = 0,
    val currentIndex: Int = 0,
    val activeVideoUri: String? = null,
    val positionMs: Long = 0L,
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class SafFolderAccessStatus(
    val treeUri: String,
    val displayName: String,
    val isAccessible: Boolean
)

interface VideoRepository {
    val videos: Flow<List<VideoItem>>
    val history: Flow<List<VideoHistoryEntry>>
    val favoriteVideoUris: Flow<Set<String>>
    val videoCollections: Flow<List<VideoCollection>>
    val isScanning: Flow<Boolean>
    val revokedVideoSafFolders: Flow<List<SafFolderAccessStatus>>

    suspend fun scanVideos(incremental: Boolean = false)
    suspend fun validateVideoSafAccess() {}
    fun getCachedHistoryForVideo(videoUri: String): VideoHistoryEntry? = null
    suspend fun getHistoryForVideo(videoUri: String): VideoHistoryEntry?
    suspend fun saveVideoProgress(
        videoUri: String,
        title: String,
        positionMs: Long,
        durationMs: Long,
        isCompleted: Boolean
    )
    suspend fun forgetVideoProgress(videoUri: String)
    suspend fun clearVideoHistory()
    suspend fun toggleFavoriteVideo(videoUri: String, title: String)
    suspend fun removeDeletedVideo(videoUri: String)

    suspend fun createVideoCollection(name: String): Long
    suspend fun renameVideoCollection(collectionId: Long, newName: String)
    suspend fun deleteVideoCollection(collectionId: Long)
    suspend fun addVideoToCollection(collectionId: Long, videoUri: String)
    suspend fun addVideosToCollection(collectionId: Long, videoUris: Collection<String>)
    suspend fun removeVideoFromCollection(collectionId: Long, videoUri: String)
    suspend fun reorderVideoCollectionItem(collectionId: Long, fromIndex: Int, toIndex: Int)

    fun registerPlaybackQueue(queueUris: List<String>, startIndex: Int = 0): String = ""
    suspend fun registerPlaybackQueueDurable(
        queueUris: List<String>,
        startIndex: Int = 0,
        activeVideoUri: String? = null,
        positionMs: Long = 0L
    ): Result<String> = Result.failure(UnsupportedOperationException())

    suspend fun resolvePlaybackQueue(sessionId: String): List<String> = emptyList()
    suspend fun resolvePlaybackQueueSession(sessionId: String): VideoQueueSessionData? = null
    suspend fun updatePlaybackQueuePosition(
        sessionId: String,
        currentIndex: Int,
        activeVideoUri: String?,
        positionMs: Long
    ): Result<Unit> = Result.success(Unit)

    fun acquirePlaybackQueueSession(sessionId: String) {}
    suspend fun releasePlaybackQueueSession(sessionId: String, deleteIfUnused: Boolean = true) {}
    suspend fun clearPlaybackQueue(sessionId: String) {}
}
