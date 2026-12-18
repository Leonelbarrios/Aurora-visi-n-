package com.example.domain.repository

import com.example.domain.model.Playlist
import com.example.domain.model.Track
import kotlinx.coroutines.flow.Flow

interface MusicRepository {
    val tracks: Flow<List<Track>>
    val isScanning: Flow<Boolean>
    val favoriteUris: Flow<Set<String>>
    val recentlyPlayed: Flow<List<Track>>
    val playlists: Flow<List<Playlist>>

    suspend fun scanLibrary(incremental: Boolean = false)
    suspend fun toggleFavorite(trackUri: String)
    suspend fun recordTrackPlayed(track: Track)
    suspend fun createPlaylist(name: String): Long
    suspend fun renamePlaylist(playlistId: Long, newName: String)
    suspend fun deletePlaylist(playlistId: Long)
    suspend fun addTrackToPlaylist(playlistId: Long, trackUri: String)
    suspend fun removeTrackFromPlaylist(playlistId: Long, trackUri: String)
    suspend fun reorderPlaylistTrack(playlistId: Long, fromIndex: Int, toIndex: Int)
}
