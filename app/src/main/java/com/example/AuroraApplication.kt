package com.example

import android.app.Application
import android.content.ComponentCallbacks2
import com.example.data.local.AuroraDatabase
import com.example.data.repository.MusicRepositoryImpl
import com.example.data.repository.VideoRepositoryImpl
import com.example.domain.repository.MusicRepository
import com.example.domain.repository.VideoRepository
import com.example.gaming.AuroraGamingEngine
import com.example.library.MediaStoreScanner
import com.example.library.VideoMediaScanner
import com.example.lyrics.OfflineLyricsRepository
import com.example.performance.ArtworkCache
import com.example.performance.GamingModeController
import com.example.performance.MemoryMonitor
import com.example.playback.AuroraEqualizerManager
import com.example.playback.AuroraMediaCoordinator
import com.example.playback.AuroraPlaybackController
import com.example.preferences.AuroraPreferences
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AuroraApplication : Application(), ComponentCallbacks2 {

    private val appScopeExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e("AuroraAppScope", "Uncaught coroutine failure in AuroraApplication.appScope", throwable)
    }

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + appScopeExceptionHandler)

    lateinit var preferences: AuroraPreferences
        private set
    lateinit var artworkCache: ArtworkCache
        private set
    lateinit var gamingModeController: GamingModeController
        private set
    lateinit var gamingEngine: AuroraGamingEngine
        private set
    lateinit var memoryMonitor: MemoryMonitor
        private set
    lateinit var equalizerManager: AuroraEqualizerManager
        private set
    lateinit var playbackController: AuroraPlaybackController
        private set
    lateinit var mediaCoordinator: AuroraMediaCoordinator
        private set
    lateinit var musicRepository: MusicRepository
        private set
    lateinit var videoRepository: VideoRepository
        private set
    lateinit var lyricsRepository: OfflineLyricsRepository
        private set

    override fun onCreate() {
        super.onCreate()
        setTheme(R.style.Theme_AuroraMusic)
        preferences = AuroraPreferences(this)
        // Start DataStore read off main thread as early as possible to reduce initial blocking wait
        appScope.launch {
            runCatching { preferences.getSnapshot() }
        }
        artworkCache = ArtworkCache(this)
        gamingModeController = GamingModeController(artworkCache)
        gamingEngine = AuroraGamingEngine(gamingModeController)
        memoryMonitor = MemoryMonitor(this, artworkCache)
        equalizerManager = AuroraEqualizerManager()
        playbackController = AuroraPlaybackController(
            context = this,
            preferences = preferences,
            gamingModeController = gamingModeController
        )
        mediaCoordinator = AuroraMediaCoordinator(playbackController)
        playbackController.setOnMusicStartingListener {
            mediaCoordinator.onMusicPlaybackStarting()
        }

        val db = AuroraDatabase.getInstance(this)
        val scanner = MediaStoreScanner(this)
        musicRepository = MusicRepositoryImpl(
            scanner = scanner,
            dao = db.auroraDao(),
            preferences = preferences,
            gamingModeController = gamingModeController
        )
        val videoScanner = VideoMediaScanner(this)
        videoRepository = VideoRepositoryImpl(
            scanner = videoScanner,
            dao = db.auroraDao(),
            preferences = preferences,
            gamingModeController = gamingModeController
        )
        lyricsRepository = OfflineLyricsRepository(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        artworkCache.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            lyricsRepository.clearCache()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        artworkCache.clearAll()
        lyricsRepository.clearCache()
    }
}
