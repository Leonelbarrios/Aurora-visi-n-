package com.example.ui.common

import com.example.domain.model.VideoItem

interface AuroraHostNavigator {
    fun requestAudioPermission()
    fun requestVideoPermission()
    fun launchSafFolderPicker()
    fun launchVideoSafFolderPicker(expectedTreeUri: String? = null)
    fun openLibraryScreen()
    fun openVideosScreen()
    fun openLibraryFolders()
    fun openLibraryFavorites()
    fun openLibraryAlbums()
    fun openLibraryArtists()
    fun openLibraryAlbumGroup(albumName: String, albumId: Long? = null)
    fun openLibraryArtistGroup(artistName: String)
    fun openPlaylistsScreen()
    fun openCollectionsVideosTab()
    fun openSearchScreen()
    fun openSettingsScreen()
    fun openSettingsCategoryScreen(categoryKey: String)
    fun openPersonalizationScreen()
    fun replayCosmicSplash()
    fun openControlCenter()
    fun openNowPlayingScreen()
    fun openEqualizerScreen()
    fun openLyricsScreen()
    fun openMusicStatsScreen()
    fun openPlaylistDetailScreen(playlistId: Long)
    fun openVideoCollectionDetailScreen(collectionId: Long)
    fun openVideoPlayer(
        video: VideoItem,
        startFromBeginning: Boolean = false,
        queue: List<VideoItem> = emptyList(),
        startIndex: Int = -1
    )
    fun navigateBack()
}
