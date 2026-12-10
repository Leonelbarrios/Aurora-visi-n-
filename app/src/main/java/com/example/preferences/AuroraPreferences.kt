package com.example.preferences

import android.content.Context
import androidx.datastore.core.DataStore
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
import com.example.domain.model.AuroraRepeatMode
import com.example.domain.model.GamingProfile
import com.example.domain.model.InterruptionPolicy
import com.example.domain.model.ThemePreference
import com.example.domain.model.VideoOrientationMode
import com.example.domain.model.VisualQuality
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

data class AuroraPrefsSnapshot(
    val themePreference: ThemePreference = ThemePreference.DARK,
    val gamingProfile: GamingProfile = GamingProfile.OFF,
    val visualQuality: VisualQuality = VisualQuality.ULTRA_LIGHT,
    val interruptionPolicy: InterruptionPolicy = InterruptionPolicy.DUCK_VOLUME,
    val shuffleEnabled: Boolean = false,
    val repeatMode: AuroraRepeatMode = AuroraRepeatMode.OFF,
    val lastTrackUri: String? = null,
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
    val lastVideoScanTimestampMs: Long = 0L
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
    }

    private val defaultVisualQuality: VisualQuality by lazy {
        if (DeviceTierHelper.inspect(context).recommendedUltraLight) {
            VisualQuality.ULTRA_LIGHT
        } else {
            VisualQuality.STANDARD
        }
    }

    val prefsFlow: Flow<AuroraPrefsSnapshot> = dataStore.data.map { prefs ->
        AuroraPrefsSnapshot(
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
            lastVideoScanTimestampMs = prefs[Keys.LAST_VIDEO_SCAN_MS] ?: 0L
        )
    }

    suspend fun getSnapshot(): AuroraPrefsSnapshot = prefsFlow.first()

    suspend fun setUiBrightness(brightness: Float) {
        dataStore.edit { it[Keys.UI_BRIGHTNESS] = brightness.coerceIn(0.6f, 1f) }
    }

    suspend fun setThemePreference(theme: ThemePreference) {
        dataStore.edit { it[Keys.THEME] = theme.name }
    }

    suspend fun setGamingProfile(profile: GamingProfile) {
        dataStore.edit { it[Keys.GAMING_PROFILE] = profile.name }
    }

    suspend fun setVisualQuality(quality: VisualQuality) {
        dataStore.edit { it[Keys.VISUAL_QUALITY] = quality.name }
    }

    suspend fun setInterruptionPolicy(policy: InterruptionPolicy) {
        dataStore.edit { it[Keys.INTERRUPTION_POLICY] = policy.name }
    }

    suspend fun setPlaybackModes(shuffle: Boolean, repeatMode: AuroraRepeatMode) {
        dataStore.edit {
            it[Keys.SHUFFLE] = shuffle
            it[Keys.REPEAT_MODE] = repeatMode.name
        }
    }

    suspend fun saveLastPlayback(uri: String?, positionMs: Long) {
        dataStore.edit {
            if (uri != null) {
                it[Keys.LAST_TRACK_URI] = uri
            }
            it[Keys.LAST_POSITION_MS] = positionMs.coerceAtLeast(0L)
        }
    }

    suspend fun setPlayerVolume(volume: Float) {
        dataStore.edit { it[Keys.PLAYER_VOLUME] = volume.coerceIn(0f, 1f) }
    }

    suspend fun saveEqualizer(
        enabled: Boolean,
        presetId: String,
        bandsMb: List<Int>,
        bassStrength: Int,
        virtualizerStrength: Int,
        balance: Float
    ) {
        dataStore.edit {
            it[Keys.EQ_ENABLED] = enabled
            it[Keys.EQ_PRESET_ID] = presetId
            it[Keys.EQ_BANDS] = bandsMb.joinToString(",")
            it[Keys.EQ_BASS] = bassStrength
            it[Keys.EQ_VIRTUALIZER] = virtualizerStrength
            it[Keys.EQ_BALANCE] = balance
        }
    }

    suspend fun addSafFolder(uriString: String) {
        dataStore.edit {
            val current = it[Keys.SAF_FOLDERS] ?: emptySet()
            it[Keys.SAF_FOLDERS] = current + uriString
        }
    }

    suspend fun removeSafFolder(uriString: String) {
        dataStore.edit {
            val current = it[Keys.SAF_FOLDERS] ?: emptySet()
            it[Keys.SAF_FOLDERS] = current - uriString
        }
    }

    suspend fun setLastScanTimestamp(timestampMs: Long) {
        dataStore.edit { it[Keys.LAST_SCAN_MS] = timestampMs }
    }

    // --- Video Preferences ---
    suspend fun setVideoDefaultSpeed(speed: Float) {
        dataStore.edit { it[Keys.VIDEO_DEFAULT_SPEED] = speed.coerceIn(0.5f, 2.0f) }
    }

    suspend fun setVideoSeekSeconds(seconds: Int) {
        dataStore.edit { it[Keys.VIDEO_SEEK_SECONDS] = seconds.coerceIn(5, 30) }
    }

    suspend fun setVideoGesturesEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.VIDEO_GESTURES] = enabled }
    }

    suspend fun setVideoOrientationMode(mode: VideoOrientationMode) {
        dataStore.edit { it[Keys.VIDEO_ORIENTATION] = mode.name }
    }

    suspend fun setVideoSubtitleScale(scale: Float) {
        dataStore.edit { it[Keys.VIDEO_SUB_SCALE] = scale.coerceIn(0.75f, 1.5f) }
    }

    suspend fun setVideoSubtitlesEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.VIDEO_SUB_ENABLED] = enabled }
    }

    suspend fun setVideoResumePrompt(enabled: Boolean) {
        dataStore.edit { it[Keys.VIDEO_RESUME_PROMPT] = enabled }
    }

    suspend fun setVideoPipEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.VIDEO_PIP_ENABLED] = enabled }
    }

    suspend fun addVideoSafFolder(uriString: String) {
        dataStore.edit {
            val current = it[Keys.VIDEO_SAF_FOLDERS] ?: emptySet()
            it[Keys.VIDEO_SAF_FOLDERS] = current + uriString
        }
    }

    suspend fun removeVideoSafFolder(uriString: String) {
        dataStore.edit {
            val current = it[Keys.VIDEO_SAF_FOLDERS] ?: emptySet()
            it[Keys.VIDEO_SAF_FOLDERS] = current - uriString
        }
    }

    suspend fun setLastVideoScanTimestamp(timestampMs: Long) {
        dataStore.edit { it[Keys.LAST_VIDEO_SCAN_MS] = timestampMs }
    }

    private fun parseBands(raw: String?): List<Int> {
        if (raw.isNullOrBlank()) return listOf(0, 0, 0, 0, 0)
        val parsed = raw.split(",").mapNotNull { it.trim().toIntOrNull() }
        return if (parsed.isEmpty()) listOf(0, 0, 0, 0, 0) else parsed
    }
}
