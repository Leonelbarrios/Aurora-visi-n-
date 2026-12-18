package com.example.domain.model

data class Track(
    val id: Long,
    val contentUri: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val durationMs: Long,
    val folderPath: String,
    val folderName: String,
    val genre: String,
    val dateAddedSec: Long,
    val mimeType: String,
    val sizeBytes: Long,
    val artworkUri: String? = null,
    val isSafSource: Boolean = false
)

data class ArtistGroup(
    val name: String,
    val albumCount: Int,
    val tracks: List<Track>
)

data class AlbumGroup(
    val id: Long,
    val name: String,
    val artist: String,
    val artworkUri: String?,
    val tracks: List<Track>
)

data class FolderGroup(
    val name: String,
    val path: String,
    val isSafTree: Boolean = false,
    val treeUri: String? = null,
    val tracks: List<Track>
)

data class GenreGroup(
    val name: String,
    val tracks: List<Track>
)

data class Playlist(
    val id: Long,
    val name: String,
    val createdAtMs: Long,
    val tracks: List<Track>
)

enum class GamingProfile {
    OFF,       // PREMIUM_MODE
    BALANCED,  // GAMING_BALANCED
    EXTREME    // GAMING_EXTREME
}

enum class ThemePreference {
    SYSTEM,
    DARK,
    LIGHT
}

enum class VisualQuality {
    ULTRA_LIGHT,
    STANDARD
}

enum class AuroraAccentStyle(val label: String) {
    CYAN("Aurora Polar"),
    EMERALD("Boreal Esmeralda"),
    VIOLET("Nebulosa Violeta"),
    CORAL("Supernova Coral"),
    GOLD("Corona Solar")
}

enum class AuroraBackdropStyle(val label: String) {
    AURORA_GLOW("Nebulosa Aurora"),
    DEEP_SPACE("Cosmos Profundo"),
    PURE_BLACK("OLED Puro")
}

enum class AuroraCornerStyle(val label: String, val cardRadiusDp: Int, val artworkRadiusDp: Int) {
    COMPACT("Compacto", 12, 12),
    ROUNDED("Liquid Glass", 18, 22),
    PILL("Suave Ultra", 24, 28)
}

enum class AuroraUiDensity(val label: String, val scalePadding: Float) {
    COMPACT("Compacta", 0.82f),
    BALANCED("Equilibrada", 1.0f),
    SPACIOUS("Amplia", 1.18f)
}

enum class NowPlayingArtworkStyle(val label: String) {
    ROUNDED_CARD("Tarjeta Liquid"),
    VINYL_DISC("Vinilo giratorio"),
    IMMERSIVE_SQUARE("Cuadrado inmersivo")
}

enum class AuroraSplashStyle(val label: String) {
    COSMIC_AURORA("Aurora Cósmica"),
    MINIMAL_GLOW("Destello Rápido"),
    INSTANT("Instantáneo")
}

// Phase 6.5: Advanced Themes, Dynamic Color Modes, Visual Profiles & Player Customization
enum class AuroraThemePreset(val label: String, val isLight: Boolean) {
    AURORA_DARK("AURORA Dark", false),
    AURORA_LIGHT("AURORA Light", true),
    MIDNIGHT("Midnight", false),
    AMOLED_BLACK("AMOLED Black", false),
    OCEAN("Ocean", false),
    VIOLET("Violet", false),
    EMERALD("Emerald", false),
    SUNSET("Sunset", false)
}

enum class DynamicColorMode(val label: String) {
    ARTWORK_DYNAMIC("Carátula"),
    MANUAL_ACCENT("Manual"),
    THEME_ACCENT("Del tema"),
    DISABLED("Desactivado")
}

enum class AuroraVisualProfile(val label: String) {
    DEFAULT("Default"),
    MINIMAL("Minimal"),
    IMMERSIVE("Immersive"),
    AMOLED("AMOLED"),
    DYNAMIC("Dynamic"),
    GAMING("Gaming"),
    CUSTOM("Personalizado")
}

enum class AuroraProgressStyle(val label: String) {
    STANDARD("Estándar"),
    THIN("Fina"),
    CAPSULE("Cápsula")
}

enum class AuroraControlStyle(val label: String) {
    FILLED("Relleno"),
    OUTLINED("Contorno"),
    MINIMAL("Minimal")
}

enum class InterruptionPolicy {
    PAUSE_AND_RESUME,
    DUCK_VOLUME,
    PAUSE_MANUAL_RESUME
}

enum class AuroraRepeatMode {
    OFF,
    ONE,
    ALL
}

data class EqualizerPreset(
    val id: String,
    val name: String,
    val bandOffsetsMb: List<Int>,
    val bassBoost: Int,
    val virtualizer: Int
)

data class EqualizerState(
    val enabled: Boolean = false,
    val supported: Boolean = false,
    val bassSupported: Boolean = true,
    val virtualizerSupported: Boolean = true,
    val bandFrequenciesHz: List<Int> = listOf(60, 230, 910, 3600, 14000),
    val bandLevelsMb: List<Int> = listOf(0, 0, 0, 0, 0),
    val minLevelMb: Int = -1500,
    val maxLevelMb: Int = 1500,
    val bassBoostStrength: Int = 0,
    val virtualizerStrength: Int = 0,
    val balance: Float = 0f,
    val activePresetId: String = "flat"
)

data class PlaybackUiState(
    val currentTrack: Track? = null,
    val queue: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isEnded: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: AuroraRepeatMode = AuroraRepeatMode.OFF,
    val volume: Float = 1f,
    val playbackSpeed: Float = 1.0f,
    val audioSessionId: Int = 0,
    val errorMessage: String? = null,
    val sleepTimerRemainingMs: Long = 0L,
    val sleepAfterCurrentTrack: Boolean = false,
    val isServiceConnected: Boolean = false
)

data class MemoryTelemetry(
    val pssKb: Long = 0L,
    val javaHeapUsedMb: Float = 0f,
    val javaHeapMaxMb: Float = 0f,
    val artworkCacheSizeKb: Int = 0,
    val artworkCacheMaxKb: Int = 0,
    val cachedThumbnails: Int = 0,
    val isLowRamHardware: Boolean = false,
    val totalDeviceRamMb: Long = 0L,
    val activeGamingProfile: GamingProfile = GamingProfile.OFF
)
