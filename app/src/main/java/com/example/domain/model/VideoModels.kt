package com.example.domain.model

data class VideoItem(
    val id: Long,
    val contentUri: String,
    val title: String,
    val displayName: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val width: Int = 0,
    val height: Int = 0,
    val mimeType: String = "",
    val folderPath: String = "",
    val folderName: String = "",
    val dateAddedSec: Long = 0L,
    val isSafSource: Boolean = false,
    val lastPositionMs: Long = 0L,
    val isFavorite: Boolean = false,
    val isCompleted: Boolean = false,
    val lastPlayedAtMs: Long = 0L
) {
    val resolutionLabel: String
        get() = if (width > 0 && height > 0) "${width}x${height}" else ""

    val hasMeaningfulResume: Boolean
        get() = !isCompleted && lastPositionMs >= 5_000L && (durationMs <= 0L || lastPositionMs < durationMs - 5_000L)
}

data class VideoFolderGroup(
    val name: String,
    val path: String,
    val isSafTree: Boolean = false,
    val treeUri: String? = null,
    val videos: List<VideoItem>
)

data class VideoCollection(
    val id: Long,
    val name: String,
    val createdAtMs: Long,
    val videos: List<VideoItem>
)

data class VideoHistoryEntry(
    val videoUri: String,
    val title: String,
    val positionMs: Long,
    val durationMs: Long,
    val lastPlayedAtMs: Long,
    val isFavorite: Boolean,
    val isCompleted: Boolean
)

enum class VideoSortOrder(val label: String) {
    RECENT("Más recientes"),
    NAME_ASC("Nombre A–Z"),
    DURATION_DESC("Mayor duración"),
    SIZE_DESC("Mayor tamaño")
}

enum class VideoFilterTab(val label: String) {
    ALL("Todos"),
    FOLDERS("Carpetas"),
    RECENT("Recientes"),
    FAVORITES("Favoritos"),
    CONTINUE("Continuar")
}

enum class VideoAspectMode(val label: String) {
    FIT_SCREEN("Ajustar pantalla"),
    FIT_VIDEO("Ajustar vídeo"),
    CROP_ZOOM("Recortar"),
    STRETCH("Estirar")
}

enum class VideoOrientationMode(val label: String) {
    AUTO("Automática"),
    LANDSCAPE("Horizontal"),
    PORTRAIT("Vertical")
}

enum class ActiveMediaType {
    NONE,
    MUSIC,
    VIDEO
}

data class ActiveVideoSummary(
    val contentUri: String,
    val title: String,
    val durationMs: Long,
    val positionMs: Long,
    val isPlaying: Boolean
)
