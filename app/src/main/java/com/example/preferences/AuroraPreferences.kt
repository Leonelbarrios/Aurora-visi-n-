package com.example.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.example.core.DeviceTierHelper
import com.example.domain.model.AuroraAccentStyle
import com.example.domain.model.AuroraBackdropStyle
import com.example.domain.model.AuroraControlStyle
import com.example.domain.model.AuroraCornerStyle
import com.example.domain.model.AuroraProgressStyle
import com.example.domain.model.AuroraRepeatMode
import com.example.domain.model.AuroraSplashStyle
import com.example.domain.model.AuroraThemePreset
import com.example.domain.model.AuroraUiDensity
import com.example.domain.model.AuroraVisualProfile
import com.example.domain.model.DynamicColorMode
import com.example.domain.model.EqualizerPreset
import com.example.domain.model.GamingProfile
import com.example.domain.model.InterruptionPolicy
import com.example.domain.model.NowPlayingArtworkStyle
import com.example.domain.model.ThemePreference
import com.example.domain.model.VideoOrientationMode
import com.example.domain.model.VisualQuality
import com.example.ui.common.AuroraVisualProfileSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

data class AuroraPrefsSnapshot(
    val themePreference: ThemePreference = ThemePreference.DARK,
    val gamingProfile: GamingProfile = GamingProfile.OFF,
    val visualQuality: VisualQuality = VisualQuality.ULTRA_LIGHT,
    val interruptionPolicy: InterruptionPolicy = InterruptionPolicy.DUCK_VOLUME,
    val shuffleEnabled: Boolean = false,
    val repeatMode: AuroraRepeatMode = AuroraRepeatMode.OFF,
    val lastTrackUri: String? = null,
    val lastTrackTitle: String? = null,
    val lastTrackArtist: String? = null,
    val lastTrackAlbum: String? = null,
    val lastTrackArtworkUri: String? = null,
    val lastPositionMs: Long = 0L,
    val eqEnabled: Boolean = false,
    val eqPresetId: String = "flat",
    val eqBandLevelsMb: List<Int> = listOf(0, 0, 0, 0, 0),
    val eqBassStrength: Int = 0,
    val eqVirtualizerStrength: Int = 0,
    val eqBalance: Float = 0f,
    val safFolderUris: Set<String> = emptySet(),
    val lastScanTimestampMs: Long = 0L,
    val playerVolume: Float = 1f,
    val uiBrightness: Float = 1f,
    // Complete Personalization Studio preferences
    val accentStyle: AuroraAccentStyle = AuroraAccentStyle.CYAN,
    val backdropStyle: AuroraBackdropStyle = AuroraBackdropStyle.AURORA_GLOW,
    val glassSurfaceAlpha: Float = 0.90f,
    val cornerStyle: AuroraCornerStyle = AuroraCornerStyle.ROUNDED,
    val uiDensity: AuroraUiDensity = AuroraUiDensity.BALANCED,
    val artworkStyle: NowPlayingArtworkStyle = NowPlayingArtworkStyle.ROUNDED_CARD,
    val splashStyle: AuroraSplashStyle = AuroraSplashStyle.COSMIC_AURORA,
    val navLabelsVisible: Boolean = true,
    val miniArtworkVisible: Boolean = true,
    val specularBordersEnabled: Boolean = true,
    // Enhanced Music Playback settings
    val audioPlaybackSpeed: Float = 1.0f,
    val skipSilenceEnabled: Boolean = false,
    val autoResumeOnStart: Boolean = true,
    // Video player & library preferences
    val videoDefaultSpeed: Float = 1.0f,
    val videoSeekSeconds: Int = 10,
    val videoGesturesEnabled: Boolean = true,
    val videoOrientationMode: VideoOrientationMode = VideoOrientationMode.AUTO,
    val videoSubtitleScale: Float = 1.0f,
    val videoSubtitlesEnabled: Boolean = true,
    val videoResumePrompt: Boolean = true,
    val videoPipEnabled: Boolean = true,
    val videoSafFolderUris: Set<String> = emptySet(),
    val lastVideoScanTimestampMs: Long = 0L,
    // Phase 6.3: Library & Search local preferences
    val librarySortOrder: String = "RECENT",
    val libraryAlbumsGrid: Boolean = true,
    val libraryArtistsGrid: Boolean = false,
    val searchHistory: List<String> = emptyList(),
    // Phase 6.4: Offline Lyrics & Custom Equalizer Presets
    val lyricsTextScale: Float = 1.0f,
    val manualLyricsUris: Map<String, String> = emptyMap(),
    val customEqPresets: List<EqualizerPreset> = emptyList(),
    // Phase 6.5: Advanced Themes, Dynamic Colors, Visual Profiles, Player & Widgets
    val themePreset: AuroraThemePreset = AuroraThemePreset.AURORA_DARK,
    val dynamicColorMode: DynamicColorMode = DynamicColorMode.ARTWORK_DYNAMIC,
    val manualAccentArgb: Int? = null,
    val visualProfile: AuroraVisualProfile = AuroraVisualProfile.DEFAULT,
    val npShowSecondaryInfo: Boolean = true,
    val npShowLyricsPreview: Boolean = true,
    val npCompactLayout: Boolean = false,
    val npProgressStyle: AuroraProgressStyle = AuroraProgressStyle.STANDARD,
    val npControlStyle: AuroraControlStyle = AuroraControlStyle.FILLED,
    val decorativeIntensity: Float = 1.0f,
    val animationsEnabledPref: Boolean = true,
    val miniCompactMode: Boolean = false,
    val widgetsShowArtwork: Boolean = true,
    val widgetsCompactProgress: Boolean = true
)

class AuroraPreferences(private val context: Context) {

    private val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
        produceFile = { context.preferencesDataStoreFile("aurora_preferences") }
    )

    private object Keys {
        val THEME = stringPreferencesKey("theme_pref")
        val GAMING_PROFILE = stringPreferencesKey("gaming_profile")
        val VISUAL_QUALITY = stringPreferencesKey("visual_quality")
        val INTERRUPTION_POLICY = stringPreferencesKey("interruption_policy")
        val SHUFFLE = booleanPreferencesKey("shuffle_enabled")
        val REPEAT_MODE = stringPreferencesKey("repeat_mode")
        val LAST_TRACK_URI = stringPreferencesKey("last_track_uri")
        val LAST_TRACK_TITLE = stringPreferencesKey("last_track_title")
        val LAST_TRACK_ARTIST = stringPreferencesKey("last_track_artist")
        val LAST_TRACK_ALBUM = stringPreferencesKey("last_track_album")
        val LAST_TRACK_ARTWORK_URI = stringPreferencesKey("last_track_artwork_uri")
        val LAST_POSITION_MS = longPreferencesKey("last_position_ms")
        val EQ_ENABLED = booleanPreferencesKey("eq_enabled")
        val EQ_PRESET_ID = stringPreferencesKey("eq_preset_id")
        val EQ_BANDS = stringPreferencesKey("eq_bands")
        val EQ_BASS = intPreferencesKey("eq_bass")
        val EQ_VIRTUALIZER = intPreferencesKey("eq_virtualizer")
        val EQ_BALANCE = floatPreferencesKey("eq_balance")
        val SAF_FOLDERS = stringSetPreferencesKey("saf_folders")
        val LAST_SCAN_MS = longPreferencesKey("last_scan_ms")
        val PLAYER_VOLUME = floatPreferencesKey("player_volume")
        val UI_BRIGHTNESS = floatPreferencesKey("ui_brightness")

        val ACCENT_STYLE = stringPreferencesKey("accent_style")
        val BACKDROP_STYLE = stringPreferencesKey("backdrop_style")
        val GLASS_ALPHA = floatPreferencesKey("glass_surface_alpha")
        val CORNER_STYLE = stringPreferencesKey("corner_style")
        val UI_DENSITY = stringPreferencesKey("ui_density")
        val ARTWORK_STYLE = stringPreferencesKey("artwork_style")
        val SPLASH_STYLE = stringPreferencesKey("splash_style")
        val NAV_LABELS_VISIBLE = booleanPreferencesKey("nav_labels_visible")
        val MINI_ARTWORK_VISIBLE = booleanPreferencesKey("mini_artwork_visible")
        val SPECULAR_BORDERS = booleanPreferencesKey("specular_borders")

        val AUDIO_SPEED = floatPreferencesKey("audio_playback_speed")
        val SKIP_SILENCE = booleanPreferencesKey("skip_silence_enabled")
        val AUTO_RESUME_START = booleanPreferencesKey("auto_resume_on_start")

        val VIDEO_DEFAULT_SPEED = floatPreferencesKey("video_default_speed")
        val VIDEO_SEEK_SECONDS = intPreferencesKey("video_seek_seconds")
        val VIDEO_GESTURES = booleanPreferencesKey("video_gestures")
        val VIDEO_ORIENTATION = stringPreferencesKey("video_orientation")
        val VIDEO_SUB_SCALE = floatPreferencesKey("video_sub_scale")
        val VIDEO_SUB_ENABLED = booleanPreferencesKey("video_sub_enabled")
        val VIDEO_RESUME_PROMPT = booleanPreferencesKey("video_resume_prompt")
        val VIDEO_PIP_ENABLED = booleanPreferencesKey("video_pip_enabled")
        val VIDEO_SAF_FOLDERS = stringSetPreferencesKey("video_saf_folders")
        val LAST_VIDEO_SCAN_MS = longPreferencesKey("last_video_scan_ms")
        val VIDEO_QUEUE_SESSIONS = stringPreferencesKey("video_queue_sessions_json")

        val LIBRARY_SORT_ORDER = stringPreferencesKey("library_sort_order")
        val LIBRARY_ALBUMS_GRID = booleanPreferencesKey("library_albums_grid")
        val LIBRARY_ARTISTS_GRID = booleanPreferencesKey("library_artists_grid")
        val SEARCH_HISTORY_JSON = stringPreferencesKey("search_history_json")

        val LYRICS_TEXT_SCALE = floatPreferencesKey("lyrics_text_scale")
        val MANUAL_LYRICS_URIS_JSON = stringPreferencesKey("manual_lyrics_uris_json")
        val EQ_CUSTOM_PRESETS_JSON = stringPreferencesKey("eq_custom_presets_json")

        val THEME_PRESET = stringPreferencesKey("theme_preset")
        val DYNAMIC_COLOR_MODE = stringPreferencesKey("dynamic_color_mode")
        val MANUAL_ACCENT_ARGB = intPreferencesKey("manual_accent_argb")
        val VISUAL_PROFILE = stringPreferencesKey("visual_profile")
        val NP_SHOW_SECONDARY_INFO = booleanPreferencesKey("np_show_secondary_info")
        val NP_SHOW_LYRICS_PREVIEW = booleanPreferencesKey("np_show_lyrics_preview")
        val NP_COMPACT_LAYOUT = booleanPreferencesKey("np_compact_layout")
        val NP_PROGRESS_STYLE = stringPreferencesKey("np_progress_style")
        val NP_CONTROL_STYLE = stringPreferencesKey("np_control_style")
        val DECORATIVE_INTENSITY = floatPreferencesKey("decorative_intensity")
        val ANIMATIONS_ENABLED_PREF = booleanPreferencesKey("animations_enabled_pref")
        val MINI_COMPACT_MODE = booleanPreferencesKey("mini_compact_mode")
        val WIDGETS_SHOW_ARTWORK = booleanPreferencesKey("widgets_show_artwork")
        val WIDGETS_COMPACT_PROGRESS = booleanPreferencesKey("widgets_compact_progress")
    }

    private val defaultVisualQuality: VisualQuality by lazy {
        if (DeviceTierHelper.inspect(context).recommendedUltraLight) {
            VisualQuality.ULTRA_LIGHT
        } else {
            VisualQuality.STANDARD
        }
    }

    @Volatile
    private var latestSnapshot: AuroraPrefsSnapshot? = null

    private fun mapPreferences(prefs: Preferences): AuroraPrefsSnapshot {
        return AuroraPrefsSnapshot(
            themePreference = prefs[Keys.THEME]?.let { runCatching { ThemePreference.valueOf(it) }.getOrNull() }
                ?: ThemePreference.DARK,
            gamingProfile = prefs[Keys.GAMING_PROFILE]?.let { runCatching { GamingProfile.valueOf(it) }.getOrNull() }
                ?: GamingProfile.OFF,
            visualQuality = prefs[Keys.VISUAL_QUALITY]?.let { runCatching { VisualQuality.valueOf(it) }.getOrNull() }
                ?: defaultVisualQuality,
            interruptionPolicy = prefs[Keys.INTERRUPTION_POLICY]?.let {
                runCatching { InterruptionPolicy.valueOf(it) }.getOrNull()
            } ?: InterruptionPolicy.DUCK_VOLUME,
            shuffleEnabled = prefs[Keys.SHUFFLE] ?: false,
            repeatMode = prefs[Keys.REPEAT_MODE]?.let { runCatching { AuroraRepeatMode.valueOf(it) }.getOrNull() }
                ?: AuroraRepeatMode.OFF,
            lastTrackUri = prefs[Keys.LAST_TRACK_URI],
            lastTrackTitle = prefs[Keys.LAST_TRACK_TITLE],
            lastTrackArtist = prefs[Keys.LAST_TRACK_ARTIST],
            lastTrackAlbum = prefs[Keys.LAST_TRACK_ALBUM],
            lastTrackArtworkUri = prefs[Keys.LAST_TRACK_ARTWORK_URI],
            lastPositionMs = prefs[Keys.LAST_POSITION_MS] ?: 0L,
            eqEnabled = prefs[Keys.EQ_ENABLED] ?: false,
            eqPresetId = prefs[Keys.EQ_PRESET_ID] ?: "flat",
            eqBandLevelsMb = parseBands(prefs[Keys.EQ_BANDS]),
            eqBassStrength = prefs[Keys.EQ_BASS] ?: 0,
            eqVirtualizerStrength = prefs[Keys.EQ_VIRTUALIZER] ?: 0,
            eqBalance = prefs[Keys.EQ_BALANCE] ?: 0f,
            safFolderUris = prefs[Keys.SAF_FOLDERS] ?: emptySet(),
            lastScanTimestampMs = prefs[Keys.LAST_SCAN_MS] ?: 0L,
            playerVolume = prefs[Keys.PLAYER_VOLUME] ?: 1f,
            uiBrightness = (prefs[Keys.UI_BRIGHTNESS] ?: 1f).coerceIn(0.6f, 1f),
            accentStyle = prefs[Keys.ACCENT_STYLE]?.let {
                runCatching { AuroraAccentStyle.valueOf(it) }.getOrNull()
            } ?: AuroraAccentStyle.CYAN,
            backdropStyle = prefs[Keys.BACKDROP_STYLE]?.let {
                runCatching { AuroraBackdropStyle.valueOf(it) }.getOrNull()
            } ?: AuroraBackdropStyle.AURORA_GLOW,
            glassSurfaceAlpha = (prefs[Keys.GLASS_ALPHA] ?: 0.90f).coerceIn(0.55f, 1.0f),
            cornerStyle = prefs[Keys.CORNER_STYLE]?.let {
                runCatching { AuroraCornerStyle.valueOf(it) }.getOrNull()
            } ?: AuroraCornerStyle.ROUNDED,
            uiDensity = prefs[Keys.UI_DENSITY]?.let {
                runCatching { AuroraUiDensity.valueOf(it) }.getOrNull()
            } ?: AuroraUiDensity.BALANCED,
            artworkStyle = prefs[Keys.ARTWORK_STYLE]?.let {
                runCatching { NowPlayingArtworkStyle.valueOf(it) }.getOrNull()
            } ?: NowPlayingArtworkStyle.ROUNDED_CARD,
            splashStyle = prefs[Keys.SPLASH_STYLE]?.let {
                runCatching { AuroraSplashStyle.valueOf(it) }.getOrNull()
            } ?: AuroraSplashStyle.COSMIC_AURORA,
            navLabelsVisible = prefs[Keys.NAV_LABELS_VISIBLE] ?: true,
            miniArtworkVisible = prefs[Keys.MINI_ARTWORK_VISIBLE] ?: true,
            specularBordersEnabled = prefs[Keys.SPECULAR_BORDERS] ?: true,
            audioPlaybackSpeed = (prefs[Keys.AUDIO_SPEED] ?: 1.0f).coerceIn(0.75f, 2.0f),
            skipSilenceEnabled = prefs[Keys.SKIP_SILENCE] ?: false,
            autoResumeOnStart = prefs[Keys.AUTO_RESUME_START] ?: true,
            videoDefaultSpeed = (prefs[Keys.VIDEO_DEFAULT_SPEED] ?: 1.0f).coerceIn(0.5f, 2.0f),
            videoSeekSeconds = (prefs[Keys.VIDEO_SEEK_SECONDS] ?: 10).coerceIn(5, 30),
            videoGesturesEnabled = prefs[Keys.VIDEO_GESTURES] ?: true,
            videoOrientationMode = prefs[Keys.VIDEO_ORIENTATION]?.let {
                runCatching { VideoOrientationMode.valueOf(it) }.getOrNull()
            } ?: VideoOrientationMode.AUTO,
            videoSubtitleScale = (prefs[Keys.VIDEO_SUB_SCALE] ?: 1.0f).coerceIn(0.75f, 1.5f),
            videoSubtitlesEnabled = prefs[Keys.VIDEO_SUB_ENABLED] ?: true,
            videoResumePrompt = prefs[Keys.VIDEO_RESUME_PROMPT] ?: true,
            videoPipEnabled = prefs[Keys.VIDEO_PIP_ENABLED] ?: true,
            videoSafFolderUris = prefs[Keys.VIDEO_SAF_FOLDERS] ?: emptySet(),
            lastVideoScanTimestampMs = prefs[Keys.LAST_VIDEO_SCAN_MS] ?: 0L,
            librarySortOrder = prefs[Keys.LIBRARY_SORT_ORDER] ?: "RECENT",
            libraryAlbumsGrid = prefs[Keys.LIBRARY_ALBUMS_GRID] ?: true,
            libraryArtistsGrid = prefs[Keys.LIBRARY_ARTISTS_GRID] ?: false,
            searchHistory = parseSearchHistory(prefs[Keys.SEARCH_HISTORY_JSON]),
            lyricsTextScale = (prefs[Keys.LYRICS_TEXT_SCALE] ?: 1.0f).coerceIn(0.85f, 1.45f),
            manualLyricsUris = parseManualLyricsMap(prefs[Keys.MANUAL_LYRICS_URIS_JSON]),
            customEqPresets = parseCustomEqPresets(prefs[Keys.EQ_CUSTOM_PRESETS_JSON]),
            themePreset = prefs[Keys.THEME_PRESET]?.let {
                runCatching { AuroraThemePreset.valueOf(it) }.getOrNull()
            } ?: when (prefs[Keys.THEME]?.let { runCatching { ThemePreference.valueOf(it) }.getOrNull() }) {
                ThemePreference.LIGHT -> AuroraThemePreset.AURORA_LIGHT
                else -> AuroraThemePreset.AURORA_DARK
            },
            dynamicColorMode = prefs[Keys.DYNAMIC_COLOR_MODE]?.let {
                runCatching { DynamicColorMode.valueOf(it) }.getOrNull()
            } ?: DynamicColorMode.ARTWORK_DYNAMIC,
            manualAccentArgb = prefs[Keys.MANUAL_ACCENT_ARGB],
            visualProfile = prefs[Keys.VISUAL_PROFILE]?.let {
                runCatching { AuroraVisualProfile.valueOf(it) }.getOrNull()
            } ?: AuroraVisualProfile.DEFAULT,
            npShowSecondaryInfo = prefs[Keys.NP_SHOW_SECONDARY_INFO] ?: true,
            npShowLyricsPreview = prefs[Keys.NP_SHOW_LYRICS_PREVIEW] ?: true,
            npCompactLayout = prefs[Keys.NP_COMPACT_LAYOUT] ?: false,
            npProgressStyle = prefs[Keys.NP_PROGRESS_STYLE]?.let {
                runCatching { AuroraProgressStyle.valueOf(it) }.getOrNull()
            } ?: AuroraProgressStyle.STANDARD,
            npControlStyle = prefs[Keys.NP_CONTROL_STYLE]?.let {
                runCatching { AuroraControlStyle.valueOf(it) }.getOrNull()
            } ?: AuroraControlStyle.FILLED,
            decorativeIntensity = (prefs[Keys.DECORATIVE_INTENSITY] ?: 1.0f).coerceIn(0f, 1f),
            animationsEnabledPref = prefs[Keys.ANIMATIONS_ENABLED_PREF] ?: true,
            miniCompactMode = prefs[Keys.MINI_COMPACT_MODE] ?: false,
            widgetsShowArtwork = prefs[Keys.WIDGETS_SHOW_ARTWORK] ?: true,
            widgetsCompactProgress = prefs[Keys.WIDGETS_COMPACT_PROGRESS] ?: true
        )
    }

    val prefsFlow: Flow<AuroraPrefsSnapshot> = dataStore.data.map { prefs ->
        mapPreferences(prefs).also { latestSnapshot = it }
    }

    suspend fun getSnapshot(): AuroraPrefsSnapshot = prefsFlow.first()

    fun getInitialSnapshotBlocking(): AuroraPrefsSnapshot {
        latestSnapshot?.let { return it }
        val loaded = runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(500L) { prefsFlow.first() }
        } ?: AuroraPrefsSnapshot(visualQuality = defaultVisualQuality)
        latestSnapshot = loaded
        return loaded
    }

    private suspend inline fun editPrefs(crossinline transform: (MutablePreferences) -> Unit) {
        val updated = dataStore.edit { transform(it) }
        latestSnapshot = mapPreferences(updated)
    }

    suspend fun setUiBrightness(brightness: Float) {
        editPrefs { it[Keys.UI_BRIGHTNESS] = brightness.coerceIn(0.6f, 1f) }
    }

    suspend fun setThemePreference(theme: ThemePreference) {
        editPrefs { prefs ->
            prefs[Keys.THEME] = theme.name
            val curPreset = prefs[Keys.THEME_PRESET]?.let {
                runCatching { AuroraThemePreset.valueOf(it) }.getOrNull()
            } ?: AuroraThemePreset.AURORA_DARK
            when (theme) {
                ThemePreference.LIGHT -> prefs[Keys.THEME_PRESET] = AuroraThemePreset.AURORA_LIGHT.name
                ThemePreference.DARK -> if (curPreset.isLight) {
                    prefs[Keys.THEME_PRESET] = AuroraThemePreset.AURORA_DARK.name
                }
                ThemePreference.SYSTEM -> Unit
            }
        }
    }

    suspend fun setAccentStyle(accent: AuroraAccentStyle) {
        editPrefs { it[Keys.ACCENT_STYLE] = accent.name }
    }

    suspend fun setBackdropStyle(backdrop: AuroraBackdropStyle) {
        editPrefs { it[Keys.BACKDROP_STYLE] = backdrop.name }
    }

    suspend fun setGlassSurfaceAlpha(alpha: Float) {
        editPrefs { it[Keys.GLASS_ALPHA] = alpha.coerceIn(0.55f, 1.0f) }
    }

    suspend fun setCornerStyle(corner: AuroraCornerStyle) {
        editPrefs { it[Keys.CORNER_STYLE] = corner.name }
    }

    suspend fun setUiDensity(density: AuroraUiDensity) {
        editPrefs { it[Keys.UI_DENSITY] = density.name }
    }

    suspend fun setArtworkStyle(style: NowPlayingArtworkStyle) {
        editPrefs { it[Keys.ARTWORK_STYLE] = style.name }
    }

    suspend fun setSplashStyle(style: AuroraSplashStyle) {
        editPrefs { it[Keys.SPLASH_STYLE] = style.name }
    }

    suspend fun setNavLabelsVisible(visible: Boolean) {
        editPrefs { it[Keys.NAV_LABELS_VISIBLE] = visible }
    }

    suspend fun setMiniArtworkVisible(visible: Boolean) {
        editPrefs { it[Keys.MINI_ARTWORK_VISIBLE] = visible }
    }

    suspend fun setSpecularBordersEnabled(enabled: Boolean) {
        editPrefs { it[Keys.SPECULAR_BORDERS] = enabled }
    }

    suspend fun applyPersonalizationPreset(
        theme: ThemePreference,
        accent: AuroraAccentStyle,
        backdrop: AuroraBackdropStyle,
        glassAlpha: Float,
        corner: AuroraCornerStyle,
        density: AuroraUiDensity,
        artworkStyle: NowPlayingArtworkStyle,
        splashStyle: AuroraSplashStyle
    ) {
        editPrefs {
            it[Keys.THEME] = theme.name
            it[Keys.ACCENT_STYLE] = accent.name
            it[Keys.BACKDROP_STYLE] = backdrop.name
            it[Keys.GLASS_ALPHA] = glassAlpha.coerceIn(0.55f, 1.0f)
            it[Keys.CORNER_STYLE] = corner.name
            it[Keys.UI_DENSITY] = density.name
            it[Keys.ARTWORK_STYLE] = artworkStyle.name
            it[Keys.SPLASH_STYLE] = splashStyle.name
        }
    }

    suspend fun resetPersonalizationDefaults() {
        editPrefs {
            it[Keys.THEME] = ThemePreference.DARK.name
            it[Keys.THEME_PRESET] = AuroraThemePreset.AURORA_DARK.name
            it[Keys.ACCENT_STYLE] = AuroraAccentStyle.CYAN.name
            it[Keys.DYNAMIC_COLOR_MODE] = DynamicColorMode.ARTWORK_DYNAMIC.name
            it.remove(Keys.MANUAL_ACCENT_ARGB)
            it[Keys.VISUAL_PROFILE] = AuroraVisualProfile.DEFAULT.name
            it[Keys.BACKDROP_STYLE] = AuroraBackdropStyle.AURORA_GLOW.name
            it[Keys.GLASS_ALPHA] = 0.90f
            it[Keys.CORNER_STYLE] = AuroraCornerStyle.ROUNDED.name
            it[Keys.UI_DENSITY] = AuroraUiDensity.BALANCED.name
            it[Keys.ARTWORK_STYLE] = NowPlayingArtworkStyle.ROUNDED_CARD.name
            it[Keys.SPLASH_STYLE] = AuroraSplashStyle.COSMIC_AURORA.name
            it[Keys.NAV_LABELS_VISIBLE] = true
            it[Keys.MINI_ARTWORK_VISIBLE] = true
            it[Keys.MINI_COMPACT_MODE] = false
            it[Keys.SPECULAR_BORDERS] = true
            it[Keys.UI_BRIGHTNESS] = 1.0f
            it[Keys.NP_SHOW_SECONDARY_INFO] = true
            it[Keys.NP_SHOW_LYRICS_PREVIEW] = true
            it[Keys.NP_COMPACT_LAYOUT] = false
            it[Keys.NP_PROGRESS_STYLE] = AuroraProgressStyle.STANDARD.name
            it[Keys.NP_CONTROL_STYLE] = AuroraControlStyle.FILLED.name
            it[Keys.DECORATIVE_INTENSITY] = 1.0f
            it[Keys.ANIMATIONS_ENABLED_PREF] = true
            it[Keys.WIDGETS_SHOW_ARTWORK] = true
            it[Keys.WIDGETS_COMPACT_PROGRESS] = true
        }
    }

    // --- Phase 6.5: Theme Presets, Dynamic Color Mode, Visual Profiles, Player & Widgets ---
    suspend fun setThemePreset(preset: AuroraThemePreset) {
        editPrefs { prefs ->
            prefs[Keys.THEME_PRESET] = preset.name
            prefs[Keys.THEME] = if (preset.isLight) ThemePreference.LIGHT.name else ThemePreference.DARK.name
            prefs[Keys.VISUAL_PROFILE] = AuroraVisualProfile.CUSTOM.name
        }
    }

    suspend fun setDynamicColorMode(mode: DynamicColorMode) {
        editPrefs { prefs ->
            prefs[Keys.DYNAMIC_COLOR_MODE] = mode.name
            prefs[Keys.VISUAL_PROFILE] = AuroraVisualProfile.CUSTOM.name
        }
    }

    suspend fun setManualAccentArgb(argb: Int) {
        editPrefs { prefs ->
            prefs[Keys.MANUAL_ACCENT_ARGB] = argb
            prefs[Keys.DYNAMIC_COLOR_MODE] = DynamicColorMode.MANUAL_ACCENT.name
            prefs[Keys.VISUAL_PROFILE] = AuroraVisualProfile.CUSTOM.name
        }
    }

    suspend fun setNpShowSecondaryInfo(visible: Boolean) {
        editPrefs {
            it[Keys.NP_SHOW_SECONDARY_INFO] = visible
            it[Keys.VISUAL_PROFILE] = AuroraVisualProfile.CUSTOM.name
        }
    }

    suspend fun setNpShowLyricsPreview(visible: Boolean) {
        editPrefs {
            it[Keys.NP_SHOW_LYRICS_PREVIEW] = visible
            it[Keys.VISUAL_PROFILE] = AuroraVisualProfile.CUSTOM.name
        }
    }

    suspend fun setNpCompactLayout(compact: Boolean) {
        editPrefs {
            it[Keys.NP_COMPACT_LAYOUT] = compact
            it[Keys.VISUAL_PROFILE] = AuroraVisualProfile.CUSTOM.name
        }
    }

    suspend fun setNpProgressStyle(style: AuroraProgressStyle) {
        editPrefs {
            it[Keys.NP_PROGRESS_STYLE] = style.name
            it[Keys.VISUAL_PROFILE] = AuroraVisualProfile.CUSTOM.name
        }
    }

    suspend fun setNpControlStyle(style: AuroraControlStyle) {
        editPrefs {
            it[Keys.NP_CONTROL_STYLE] = style.name
            it[Keys.VISUAL_PROFILE] = AuroraVisualProfile.CUSTOM.name
        }
    }

    suspend fun setDecorativeIntensity(intensity: Float) {
        editPrefs {
            it[Keys.DECORATIVE_INTENSITY] = intensity.coerceIn(0f, 1f)
            it[Keys.VISUAL_PROFILE] = AuroraVisualProfile.CUSTOM.name
        }
    }

    suspend fun setAnimationsEnabledPref(enabled: Boolean) {
        editPrefs {
            it[Keys.ANIMATIONS_ENABLED_PREF] = enabled
            it[Keys.VISUAL_PROFILE] = AuroraVisualProfile.CUSTOM.name
        }
    }

    suspend fun setMiniCompactMode(compact: Boolean) {
        editPrefs {
            it[Keys.MINI_COMPACT_MODE] = compact
            it[Keys.VISUAL_PROFILE] = AuroraVisualProfile.CUSTOM.name
        }
    }

    suspend fun setWidgetsShowArtwork(show: Boolean) {
        editPrefs { it[Keys.WIDGETS_SHOW_ARTWORK] = show }
    }

    suspend fun setWidgetsCompactProgress(show: Boolean) {
        editPrefs { it[Keys.WIDGETS_COMPACT_PROGRESS] = show }
    }

    suspend fun applyVisualProfile(spec: AuroraVisualProfileSpec) {
        editPrefs { prefs ->
            prefs[Keys.VISUAL_PROFILE] = spec.profile.name
            prefs[Keys.THEME] = spec.themePreference.name
            prefs[Keys.THEME_PRESET] = spec.themePreset.name
            prefs[Keys.ACCENT_STYLE] = spec.accentStyle.name
            prefs[Keys.DYNAMIC_COLOR_MODE] = spec.dynamicColorMode.name
            prefs[Keys.BACKDROP_STYLE] = spec.backdropStyle.name
            prefs[Keys.GLASS_ALPHA] = spec.glassSurfaceAlpha.coerceIn(0.55f, 1.0f)
            prefs[Keys.CORNER_STYLE] = spec.cornerStyle.name
            prefs[Keys.UI_DENSITY] = spec.uiDensity.name
            prefs[Keys.ARTWORK_STYLE] = spec.artworkStyle.name
            prefs[Keys.SPLASH_STYLE] = spec.splashStyle.name
            prefs[Keys.SPECULAR_BORDERS] = spec.specularBordersEnabled
            prefs[Keys.NAV_LABELS_VISIBLE] = spec.navLabelsVisible
            prefs[Keys.MINI_ARTWORK_VISIBLE] = spec.miniArtworkVisible
            prefs[Keys.MINI_COMPACT_MODE] = spec.miniCompactMode
            prefs[Keys.NP_SHOW_SECONDARY_INFO] = spec.npShowSecondaryInfo
            prefs[Keys.NP_SHOW_LYRICS_PREVIEW] = spec.npShowLyricsPreview
            prefs[Keys.NP_COMPACT_LAYOUT] = spec.npCompactLayout
            prefs[Keys.NP_PROGRESS_STYLE] = spec.npProgressStyle.name
            prefs[Keys.NP_CONTROL_STYLE] = spec.npControlStyle.name
            prefs[Keys.DECORATIVE_INTENSITY] = spec.decorativeIntensity.coerceIn(0f, 1f)
            prefs[Keys.ANIMATIONS_ENABLED_PREF] = spec.animationsEnabledPref
        }
    }

    suspend fun setAudioPlaybackSpeed(speed: Float) {
        editPrefs { it[Keys.AUDIO_SPEED] = speed.coerceIn(0.75f, 2.0f) }
    }

    suspend fun setSkipSilenceEnabled(enabled: Boolean) {
        editPrefs { it[Keys.SKIP_SILENCE] = enabled }
    }

    suspend fun setAutoResumeOnStart(enabled: Boolean) {
        editPrefs { it[Keys.AUTO_RESUME_START] = enabled }
    }

    suspend fun setGamingProfile(profile: GamingProfile) {
        editPrefs { it[Keys.GAMING_PROFILE] = profile.name }
    }

    suspend fun setVisualQuality(quality: VisualQuality) {
        editPrefs { it[Keys.VISUAL_QUALITY] = quality.name }
    }

    suspend fun setInterruptionPolicy(policy: InterruptionPolicy) {
        editPrefs { it[Keys.INTERRUPTION_POLICY] = policy.name }
    }

    suspend fun setShuffleEnabled(enabled: Boolean) {
        editPrefs { it[Keys.SHUFFLE] = enabled }
    }

    suspend fun setRepeatMode(repeatMode: AuroraRepeatMode) {
        editPrefs { it[Keys.REPEAT_MODE] = repeatMode.name }
    }

    suspend fun setPlaybackModes(shuffle: Boolean, repeatMode: AuroraRepeatMode) {
        editPrefs {
            it[Keys.SHUFFLE] = shuffle
            it[Keys.REPEAT_MODE] = repeatMode.name
        }
    }

    suspend fun saveLastPlayback(
        uri: String?,
        positionMs: Long,
        title: String? = null,
        artist: String? = null,
        album: String? = null,
        artworkUri: String? = null
    ) {
        editPrefs {
            if (uri != null) {
                it[Keys.LAST_TRACK_URI] = uri
            }
            if (!title.isNullOrBlank()) {
                it[Keys.LAST_TRACK_TITLE] = title
            }
            if (!artist.isNullOrBlank()) {
                it[Keys.LAST_TRACK_ARTIST] = artist
            }
            if (!album.isNullOrBlank()) {
                it[Keys.LAST_TRACK_ALBUM] = album
            }
            if (!artworkUri.isNullOrBlank()) {
                it[Keys.LAST_TRACK_ARTWORK_URI] = artworkUri
            }
            it[Keys.LAST_POSITION_MS] = positionMs.coerceAtLeast(0L)
        }
    }

    suspend fun setPlayerVolume(volume: Float) {
        editPrefs { it[Keys.PLAYER_VOLUME] = volume.coerceIn(0f, 1f) }
    }

    suspend fun saveEqualizer(
        enabled: Boolean,
        presetId: String,
        bandsMb: List<Int>,
        bassStrength: Int,
        virtualizerStrength: Int,
        balance: Float
    ) {
        editPrefs {
            it[Keys.EQ_ENABLED] = enabled
            it[Keys.EQ_PRESET_ID] = presetId
            it[Keys.EQ_BANDS] = bandsMb.joinToString(",")
            it[Keys.EQ_BASS] = bassStrength
            it[Keys.EQ_VIRTUALIZER] = virtualizerStrength
            it[Keys.EQ_BALANCE] = balance
        }
    }

    suspend fun addSafFolder(uriString: String) {
        editPrefs { prefs ->
            val current = prefs[Keys.SAF_FOLDERS] ?: emptySet()
            if (current.none { com.example.core.SafPermissionHelper.isSameSafTree(it, uriString) }) {
                prefs[Keys.SAF_FOLDERS] = current + uriString
            }
        }
    }

    suspend fun removeSafFolder(uriString: String) {
        editPrefs { prefs ->
            val current = prefs[Keys.SAF_FOLDERS] ?: emptySet()
            prefs[Keys.SAF_FOLDERS] = current
                .filterNot { com.example.core.SafPermissionHelper.isSameSafTree(it, uriString) }
                .toSet()
        }
    }

    suspend fun setLastScanTimestamp(timestampMs: Long) {
        editPrefs { it[Keys.LAST_SCAN_MS] = timestampMs }
    }

    // --- Video Preferences ---
    suspend fun setVideoDefaultSpeed(speed: Float) {
        editPrefs { it[Keys.VIDEO_DEFAULT_SPEED] = speed.coerceIn(0.5f, 2.0f) }
    }

    suspend fun setVideoSeekSeconds(seconds: Int) {
        editPrefs { it[Keys.VIDEO_SEEK_SECONDS] = seconds.coerceIn(5, 30) }
    }

    suspend fun setVideoGesturesEnabled(enabled: Boolean) {
        editPrefs { it[Keys.VIDEO_GESTURES] = enabled }
    }

    suspend fun setVideoOrientationMode(mode: VideoOrientationMode) {
        editPrefs { it[Keys.VIDEO_ORIENTATION] = mode.name }
    }

    suspend fun setVideoSubtitleScale(scale: Float) {
        editPrefs { it[Keys.VIDEO_SUB_SCALE] = scale.coerceIn(0.75f, 1.5f) }
    }

    suspend fun setVideoSubtitlesEnabled(enabled: Boolean) {
        editPrefs { it[Keys.VIDEO_SUB_ENABLED] = enabled }
    }

    suspend fun setVideoResumePrompt(enabled: Boolean) {
        editPrefs { it[Keys.VIDEO_RESUME_PROMPT] = enabled }
    }

    suspend fun setVideoPipEnabled(enabled: Boolean) {
        editPrefs { it[Keys.VIDEO_PIP_ENABLED] = enabled }
    }

    suspend fun addVideoSafFolder(uriString: String) {
        editPrefs { prefs ->
            val current = prefs[Keys.VIDEO_SAF_FOLDERS] ?: emptySet()
            if (current.none { com.example.core.SafPermissionHelper.isSameSafTree(it, uriString) }) {
                prefs[Keys.VIDEO_SAF_FOLDERS] = current + uriString
            }
        }
    }

    suspend fun removeVideoSafFolder(uriString: String) {
        editPrefs { prefs ->
            val current = prefs[Keys.VIDEO_SAF_FOLDERS] ?: emptySet()
            prefs[Keys.VIDEO_SAF_FOLDERS] = current
                .filterNot { com.example.core.SafPermissionHelper.isSameSafTree(it, uriString) }
                .toSet()
        }
    }

    suspend fun setLastVideoScanTimestamp(timestampMs: Long) {
        editPrefs { it[Keys.LAST_VIDEO_SCAN_MS] = timestampMs }
    }

    suspend fun readLegacyVideoQueueSessions(): List<Pair<String, List<String>>> {
        val raw = dataStore.data.first()[Keys.VIDEO_QUEUE_SESSIONS]
        return parseQueueSessions(raw)
    }

    suspend fun hasLegacyVideoQueueSessions(): Boolean {
        return !dataStore.data.first()[Keys.VIDEO_QUEUE_SESSIONS].isNullOrBlank()
    }

    suspend fun clearLegacyVideoQueueSessions() {
        editPrefs { prefs ->
            prefs.remove(Keys.VIDEO_QUEUE_SESSIONS)
        }
    }

    suspend fun seedLegacyVideoQueueSessionsForTest(sessions: List<Pair<String, List<String>>>) {
        if (sessions.isEmpty()) return
        editPrefs { prefs ->
            prefs[Keys.VIDEO_QUEUE_SESSIONS] = encodeQueueSessions(sessions)
        }
    }

    private fun parseQueueSessions(raw: String?): List<Pair<String, List<String>>> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    val urisJson = obj.optJSONArray("uris") ?: continue
                    if (id.isBlank()) continue
                    val uris = buildList {
                        for (j in 0 until urisJson.length()) {
                            val u = urisJson.optString(j)
                            if (u.isNotBlank()) add(u)
                        }
                    }
                    if (uris.isNotEmpty()) add(id to uris)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeQueueSessions(sessions: List<Pair<String, List<String>>>): String {
        val arr = org.json.JSONArray()
        for ((id, uris) in sessions) {
            val urisArr = org.json.JSONArray()
            uris.forEach { urisArr.put(it) }
            val obj = org.json.JSONObject().apply {
                put("id", id)
                put("uris", urisArr)
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    // --- Phase 6.3: Library & Search local preferences ---
    suspend fun setLibrarySortOrder(orderName: String) {
        editPrefs { it[Keys.LIBRARY_SORT_ORDER] = orderName }
    }

    suspend fun setLibraryAlbumsGrid(useGrid: Boolean) {
        editPrefs { it[Keys.LIBRARY_ALBUMS_GRID] = useGrid }
    }

    suspend fun setLibraryArtistsGrid(useGrid: Boolean) {
        editPrefs { it[Keys.LIBRARY_ARTISTS_GRID] = useGrid }
    }

    suspend fun addSearchHistory(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        editPrefs { prefs ->
            val current = parseSearchHistory(prefs[Keys.SEARCH_HISTORY_JSON])
            val updated = com.example.core.LocalSearchEngine.mergeSearchHistory(current, trimmed)
            prefs[Keys.SEARCH_HISTORY_JSON] = encodeSearchHistory(updated)
        }
    }

    suspend fun removeSearchHistoryItem(query: String) {
        editPrefs { prefs ->
            val current = parseSearchHistory(prefs[Keys.SEARCH_HISTORY_JSON])
            val updated = com.example.core.LocalSearchEngine.removeFromSearchHistory(current, query)
            if (updated.isEmpty()) {
                prefs.remove(Keys.SEARCH_HISTORY_JSON)
            } else {
                prefs[Keys.SEARCH_HISTORY_JSON] = encodeSearchHistory(updated)
            }
        }
    }

    suspend fun clearSearchHistory() {
        editPrefs { prefs ->
            prefs.remove(Keys.SEARCH_HISTORY_JSON)
        }
    }

    private fun parseSearchHistory(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            buildList {
                for (i in 0 until minOf(arr.length(), com.example.core.LocalSearchEngine.DEFAULT_MAX_HISTORY)) {
                    val item = arr.optString(i).trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeSearchHistory(items: List<String>): String {
        val arr = org.json.JSONArray()
        items.take(com.example.core.LocalSearchEngine.DEFAULT_MAX_HISTORY).forEach { arr.put(it) }
        return arr.toString()
    }

    private fun parseBands(raw: String?): List<Int> {
        if (raw.isNullOrBlank()) return listOf(0, 0, 0, 0, 0)
        val parsed = raw.split(",").mapNotNull { it.trim().toIntOrNull() }
        return if (parsed.isEmpty()) listOf(0, 0, 0, 0, 0) else parsed
    }

    // --- Phase 6.4: Offline Lyrics & Custom Equalizer Presets ---
    suspend fun setLyricsTextScale(scale: Float) {
        editPrefs { it[Keys.LYRICS_TEXT_SCALE] = scale.coerceIn(0.85f, 1.45f) }
    }

    suspend fun setManualLyricsUri(trackUri: String, lrcUri: String) {
        if (trackUri.isBlank() || lrcUri.isBlank()) return
        editPrefs { prefs ->
            val map = LinkedHashMap(parseManualLyricsMap(prefs[Keys.MANUAL_LYRICS_URIS_JSON]))
            map.remove(trackUri)
            map[trackUri] = lrcUri
            while (map.size > MAX_MANUAL_LYRICS_ENTRIES) {
                val eldest = map.keys.firstOrNull() ?: break
                map.remove(eldest)
            }
            prefs[Keys.MANUAL_LYRICS_URIS_JSON] = encodeManualLyricsMap(map)
        }
    }

    suspend fun removeManualLyricsUri(trackUri: String) {
        editPrefs { prefs ->
            val map = LinkedHashMap(parseManualLyricsMap(prefs[Keys.MANUAL_LYRICS_URIS_JSON]))
            if (map.remove(trackUri) != null) {
                if (map.isEmpty()) prefs.remove(Keys.MANUAL_LYRICS_URIS_JSON)
                else prefs[Keys.MANUAL_LYRICS_URIS_JSON] = encodeManualLyricsMap(map)
            }
        }
    }

    suspend fun saveCustomEqPreset(preset: EqualizerPreset) {
        editPrefs { prefs ->
            val list = parseCustomEqPresets(prefs[Keys.EQ_CUSTOM_PRESETS_JSON]).toMutableList()
            val idx = list.indexOfFirst { it.id == preset.id }
            if (idx >= 0) {
                list[idx] = preset
            } else {
                list.add(preset)
                while (list.size > com.example.playback.AuroraPresets.MAX_CUSTOM_PRESETS) {
                    list.removeAt(0)
                }
            }
            prefs[Keys.EQ_CUSTOM_PRESETS_JSON] = encodeCustomEqPresets(list)
        }
    }

    suspend fun renameCustomEqPreset(presetId: String, newName: String) {
        val cleanName = com.example.playback.AuroraPresets.sanitizeCustomPresetName(newName)
        if (cleanName.isEmpty()) return
        editPrefs { prefs ->
            val list = parseCustomEqPresets(prefs[Keys.EQ_CUSTOM_PRESETS_JSON]).map {
                if (it.id == presetId) it.copy(name = cleanName) else it
            }
            prefs[Keys.EQ_CUSTOM_PRESETS_JSON] = encodeCustomEqPresets(list)
        }
    }

    suspend fun deleteCustomEqPreset(presetId: String) {
        editPrefs { prefs ->
            val list = parseCustomEqPresets(prefs[Keys.EQ_CUSTOM_PRESETS_JSON])
                .filterNot { it.id == presetId }
            if (list.isEmpty()) {
                prefs.remove(Keys.EQ_CUSTOM_PRESETS_JSON)
            } else {
                prefs[Keys.EQ_CUSTOM_PRESETS_JSON] = encodeCustomEqPresets(list)
            }
        }
    }

    private fun parseManualLyricsMap(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = org.json.JSONObject(raw)
            val out = LinkedHashMap<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k)
                if (k.isNotBlank() && v.isNotBlank()) out[k] = v
            }
            out
        }.getOrDefault(emptyMap())
    }

    private fun encodeManualLyricsMap(map: Map<String, String>): String {
        val obj = org.json.JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        return obj.toString()
    }

    private fun parseCustomEqPresets(raw: String?): List<EqualizerPreset> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            buildList {
                for (i in 0 until minOf(arr.length(), com.example.playback.AuroraPresets.MAX_CUSTOM_PRESETS)) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    val name = obj.optString("name").trim()
                    val bandsArr = obj.optJSONArray("bands") ?: continue
                    if (id.isBlank() || name.isBlank()) continue
                    val bands = List(bandsArr.length()) { idx -> bandsArr.optInt(idx, 0) }
                    add(
                        EqualizerPreset(
                            id = id,
                            name = name,
                            bandOffsetsMb = bands,
                            bassBoost = obj.optInt("bass", 0).coerceIn(0, 1000),
                            virtualizer = obj.optInt("virt", 0).coerceIn(0, 1000)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeCustomEqPresets(presets: List<EqualizerPreset>): String {
        val arr = org.json.JSONArray()
        presets.take(com.example.playback.AuroraPresets.MAX_CUSTOM_PRESETS).forEach { preset ->
            val bandsArr = org.json.JSONArray()
            preset.bandOffsetsMb.forEach { bandsArr.put(it) }
            arr.put(
                org.json.JSONObject().apply {
                    put("id", preset.id)
                    put("name", preset.name)
                    put("bands", bandsArr)
                    put("bass", preset.bassBoost)
                    put("virt", preset.virtualizer)
                }
            )
        }
        return arr.toString()
    }

    companion object {
        private const val MAX_MANUAL_LYRICS_ENTRIES = 60
    }
}
