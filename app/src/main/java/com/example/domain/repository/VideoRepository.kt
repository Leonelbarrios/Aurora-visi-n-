package com.example.domain.repository

import com.example.domain.model.VideoCollection
import com.example.domain.model.VideoHistoryEntry
import com.example.domain.model.VideoItem
import kotlinx.coroutines.flow.Flow

interface VideoRepository {
    val videos: Flow<List<VideoItem>>
    val history: Flow<List<VideoHistoryEntry>>
    val favoriteVideoUris: Flow<Set<String>>
    val videoCollections: Flow<List<VideoCollection>>
    val isScanning: Flow<Boolean>

    suspend fun scanVideos(incremental: Boolean = false)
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
}
