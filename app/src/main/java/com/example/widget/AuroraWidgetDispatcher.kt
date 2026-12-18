package com.example.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.content.ContextCompat
import com.example.AuroraApplication
import com.example.MainActivity
import com.example.domain.model.GamingProfile
import com.example.gaming.AuroraEngineMode
import com.example.service.AuroraPlaybackService
import kotlinx.coroutines.launch

/**
 * Event-driven bridge between AuroraPlaybackService / Preferences and the 4x1 & 4x2 home widgets.
 * Zero extra background services and zero 1-second polling timers.
 */
object AuroraWidgetDispatcher {

    const val ACTION_PLAY_PAUSE = "com.example.widget.ACTION_PLAY_PAUSE"
    const val ACTION_PREV = "com.example.widget.ACTION_PREV"
    const val ACTION_NEXT = "com.example.widget.ACTION_NEXT"

    @Volatile
    private var lastKnownState: AuroraWidgetState = AuroraWidgetState()

    fun getLastKnownState(): AuroraWidgetState = lastKnownState

    fun installedWidgetCount(context: Context): Int {
        val manager = AppWidgetManager.getInstance(context) ?: return 0
        val small = runCatching {
            manager.getAppWidgetIds(ComponentName(context, AuroraWidgetSmallProvider::class.java)).size
        }.getOrDefault(0)
        val large = runCatching {
            manager.getAppWidgetIds(ComponentName(context, AuroraWidgetLargeProvider::class.java)).size
        }.getOrDefault(0)
        return small + large
    }

    fun hasAnyWidgets(context: Context): Boolean = installedWidgetCount(context) > 0

    fun pushState(
        context: Context,
        state: AuroraWidgetState,
        artwork: Bitmap? = null,
        forceEvenIfNoIds: Boolean = false
    ) {
        lastKnownState = state
        val appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(appContext) ?: return

        val smallIds = runCatching {
            manager.getAppWidgetIds(ComponentName(appContext, AuroraWidgetSmallProvider::class.java))
        }.getOrDefault(IntArray(0))
        val largeIds = runCatching {
            manager.getAppWidgetIds(ComponentName(appContext, AuroraWidgetLargeProvider::class.java))
        }.getOrDefault(IntArray(0))

        if (!forceEvenIfNoIds && smallIds.isEmpty() && largeIds.isEmpty()) return

        val safeArt = if (state.showArtwork && !state.isGamingExtreme) {
            AuroraWidgetRenderer.toBinderSafeBitmap(artwork)
        } else {
            null
        }

        if (smallIds.isNotEmpty()) {
            val rv = AuroraWidgetRenderer.buildSmall(appContext, state, safeArt)
            runCatching { manager.updateAppWidget(smallIds, rv) }
        }
        if (largeIds.isNotEmpty()) {
            val rv = AuroraWidgetRenderer.buildLarge(appContext, state, safeArt)
            runCatching { manager.updateAppWidget(largeIds, rv) }
        }
    }

    fun buildIdleStateFromPrefs(context: Context): AuroraWidgetState {
        val app = context.applicationContext as? AuroraApplication ?: return AuroraWidgetState()
        val snap = app.preferences.getInitialSnapshotBlocking()
        val isExtreme = snap.gamingProfile == GamingProfile.EXTREME ||
            app.gamingEngine.engineSpec.value.mode == AuroraEngineMode.GAMING_EXTREME
        return AuroraWidgetState(
            trackUri = snap.lastTrackUri,
            title = snap.lastTrackTitle,
            artist = snap.lastTrackArtist,
            album = snap.lastTrackAlbum,
            artworkUri = snap.lastTrackArtworkUri,
            isPlaying = false,
            positionMs = snap.lastPositionMs,
            durationMs = 0L,
            isSessionConnected = false,
            isStopped = snap.lastTrackUri.isNullOrBlank(),
            showArtwork = snap.widgetsShowArtwork,
            showProgress = snap.widgetsCompactProgress,
            isGamingExtreme = isExtreme,
            themePreset = snap.themePreset
        )
    }

    fun refreshFromCacheOrIdle(context: Context, specificSmallIds: IntArray? = null, specificLargeIds: IntArray? = null) {
        val appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(appContext) ?: return
        val app = appContext as? AuroraApplication

        val state = if (lastKnownState.trackUri != null || lastKnownState.isSessionConnected) {
            if (app != null) {
                val snap = app.preferences.getInitialSnapshotBlocking()
                val isExtreme = snap.gamingProfile == GamingProfile.EXTREME ||
                    app.gamingEngine.engineSpec.value.mode == AuroraEngineMode.GAMING_EXTREME
                lastKnownState.copy(
                    showArtwork = snap.widgetsShowArtwork,
                    showProgress = snap.widgetsCompactProgress,
                    isGamingExtreme = isExtreme,
                    themePreset = snap.themePreset
                )
            } else {
                lastKnownState
            }
        } else {
            buildIdleStateFromPrefs(appContext)
        }
        lastKnownState = state

        val cachedArt = if (app != null && state.showArtwork && !state.isGamingExtreme && !state.trackUri.isNullOrBlank()) {
            app.artworkCache.peekCachedBitmap(state.trackUri, state.artworkUri)
        } else {
            null
        }
        val safeArt = AuroraWidgetRenderer.toBinderSafeBitmap(cachedArt)

        val smallIds = specificSmallIds ?: runCatching {
            manager.getAppWidgetIds(ComponentName(appContext, AuroraWidgetSmallProvider::class.java))
        }.getOrDefault(IntArray(0))
        val largeIds = specificLargeIds ?: runCatching {
            manager.getAppWidgetIds(ComponentName(appContext, AuroraWidgetLargeProvider::class.java))
        }.getOrDefault(IntArray(0))

        if (smallIds.isNotEmpty()) {
            val rv = AuroraWidgetRenderer.buildSmall(appContext, state, safeArt)
            runCatching { manager.updateAppWidget(smallIds, rv) }
        }
        if (largeIds.isNotEmpty()) {
            val rv = AuroraWidgetRenderer.buildLarge(appContext, state, safeArt)
            runCatching { manager.updateAppWidget(largeIds, rv) }
        }

        // If artwork wasn't in RAM cache and allowed, decode compactly off main thread
        if (app != null && safeArt == null && state.showArtwork && !state.isGamingExtreme && !state.trackUri.isNullOrBlank()) {
            if (smallIds.isNotEmpty() || largeIds.isNotEmpty()) {
                app.appScope.launch {
                    val bmp = app.artworkCache.loadThumbnail(
                        trackUri = state.trackUri,
                        albumArtUri = state.artworkUri,
                        targetPx = AuroraWidgetState.MAX_WIDGET_ARTWORK_PX
                    )
                    if (bmp != null && !bmp.isRecycled) {
                        pushState(appContext, state, bmp)
                    }
                }
            }
        }
    }

    /**
     * Dispatches widget transport controls against the existing Media3 AuroraPlaybackService
     * without creating a second ExoPlayer or permanent service.
     * Uses the live service instance directly when running; otherwise starts it safely via intent
     * and falls back cleanly to launching MainActivity if Android denies background service start.
     */
    fun handleAction(context: Context, action: String?): Boolean {
        if (action != ACTION_PLAY_PAUSE && action != ACTION_PREV && action != ACTION_NEXT) {
            return false
        }
        val activeService = AuroraPlaybackService.getActiveInstance()
        if (activeService != null) {
            activeService.handleWidgetCommand(action)
            return true
        }
        val serviceIntent = Intent(context, AuroraPlaybackService::class.java).apply {
            this.action = action
        }
        val hasKnownTrack = !lastKnownState.trackUri.isNullOrBlank() ||
            !buildIdleStateFromPrefs(context).trackUri.isNullOrBlank()
        val started = if (action == ACTION_PLAY_PAUSE && hasKnownTrack) {
            runCatching {
                ContextCompat.startForegroundService(context, serviceIntent)
            }.isSuccess
        } else {
            false
        }
        if (!started) {
            runCatching {
                val open = Intent(context, MainActivity::class.java).apply {
                    this.action = MainActivity.ACTION_OPEN_NOW_PLAYING
                    putExtra(MainActivity.EXTRA_OPEN_NOW_PLAYING, true)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                context.startActivity(open)
            }
        }
        return true
    }

    fun resetForTesting() {
        lastKnownState = AuroraWidgetState()
    }
}
