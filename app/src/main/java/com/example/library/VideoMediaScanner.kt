package com.example.library

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.VisibleForTesting
import androidx.documentfile.provider.DocumentFile
import com.example.core.PermissionHelper
import com.example.domain.model.VideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class VideoMediaScanner(private val context: Context) {

    internal val appContext: Context
        get() = context.applicationContext

    private val videoExtensions = setOf("mp4", "mkv", "webm", "3gp", "m4v", "mov", "avi", "ts")

    suspend fun scanAllVideos(
        safFolderUris: Set<String>,
        existingVideos: List<VideoItem> = emptyList(),
        incrementalOnly: Boolean = false
    ): List<VideoItem> = withContext(Dispatchers.IO) {
        val resultMap = LinkedHashMap<String, VideoItem>()

        if (PermissionHelper.hasVideoPermission(context)) {
            queryMediaStore().forEach { resultMap[it.contentUri] = it }
        } else if (incrementalOnly && existingVideos.isNotEmpty()) {
            for (video in existingVideos) {
                if (!video.isSafSource && isContentUriAccessible(video.contentUri)) {
                    resultMap[video.contentUri] = video
                }
            }
        }

        val existingSafByUri = existingVideos
            .filter { it.isSafSource }
            .associateBy { it.contentUri }

        for (treeUriStr in safFolderUris) {
            scanSafTree(treeUriStr, existingSafByUri).forEach {
                resultMap.putIfAbsent(it.contentUri, it)
            }
        }

        deduplicateVideos(resultMap.values.toList())
            .sortedByDescending { it.dateAddedSec }
    }

    @VisibleForTesting
    internal fun deduplicateVideos(videos: List<VideoItem>): List<VideoItem> {
        if (videos.size <= 1) return videos
        val byUri = LinkedHashMap<String, VideoItem>(videos.size)
        val seenSignatures = HashSet<String>(videos.size)
        for (video in videos) {
            if (byUri.containsKey(video.contentUri)) continue
            val sig = videoSignature(video)
            if (sig != null && !seenSignatures.add(sig)) continue
            byUri[video.contentUri] = video
        }
        return byUri.values.toList()
    }

    private fun videoSignature(video: VideoItem): String? {
        if (video.sizeBytes <= 0L) return null
        val name = video.displayName.trim().lowercase(Locale.ROOT)
        if (name.isBlank() || name == "vídeo" || name == "vídeo local") return null
        return "$name|${video.sizeBytes}"
    }

    private fun queryMediaStore(): List<VideoItem> {
        val videos = ArrayList<VideoItem>(64)
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }

        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.TITLE,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
            @Suppress("DEPRECATION")
            MediaStore.Video.Media.DATA
        )

        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC"

        runCatching {
            context.contentResolver.query(collection, projection, null, null, sortOrder)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.TITLE)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val wCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                val hCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                val bucketCol = cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                @Suppress("DEPRECATION")
                val dataCol = cursor.getColumnIndex(MediaStore.Video.Media.DATA)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val size = cursor.getLong(sizeCol).coerceAtLeast(0L)
                    if (size <= 0L) continue

                    val displayName = cursor.getString(nameCol)?.takeIf { it.isNotBlank() } ?: "Vídeo local"
                    val title = cursor.getString(titleCol)?.takeIf { it.isNotBlank() }
                        ?: displayName.substringBeforeLast('.')
                    val duration = cursor.getLong(durCol).coerceAtLeast(0L)
                    val width = cursor.getInt(wCol).coerceAtLeast(0)
                    val height = cursor.getInt(hCol).coerceAtLeast(0)
                    val mime = cursor.getString(mimeCol)?.takeIf { it.isNotBlank() } ?: "video/mp4"
                    val dateAdded = cursor.getLong(dateCol)
                    val rawPath = if (dataCol >= 0) cursor.getString(dataCol) ?: "" else ""
                    val bucket = if (bucketCol >= 0) cursor.getString(bucketCol) else null
                    val parentFolder = rawPath.takeIf { it.isNotBlank() }?.let { File(it).parent } ?: ""
                    val folderName = bucket?.takeIf { it.isNotBlank() }
                        ?: File(parentFolder).name.ifBlank { "Vídeos" }
                    val contentUri = ContentUris.withAppendedId(collection, id).toString()

                    videos.add(
                        VideoItem(
                            id = id,
                            contentUri = contentUri,
                            title = title,
                            displayName = displayName,
                            durationMs = duration,
                            sizeBytes = size,
                            width = width,
                            height = height,
                            mimeType = mime,
                            folderPath = parentFolder.ifBlank { folderName },
                            folderName = folderName,
                            dateAddedSec = dateAdded,
                            isSafSource = false
                        )
                    )
                }
            }
        }
        return videos
    }

    private fun scanSafTree(
        treeUriString: String,
        existingSafByUri: Map<String, VideoItem>
    ): List<VideoItem> {
        val treeUri = runCatching { Uri.parse(treeUriString) }.getOrNull() ?: return emptyList()
        if (!com.example.core.SafPermissionHelper.hasPersistedReadPermission(context, treeUri)) {
            return emptyList()
        }
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return emptyList()
        if (!root.exists() || !root.canRead()) return emptyList()

        val rootName = root.name ?: "Carpeta SAF"
        val items = ArrayList<VideoItem>(32)
        val queue = ArrayDeque<Pair<DocumentFile, Int>>()
        queue.add(root to 0)

        while (queue.isNotEmpty()) {
            val (dir, depth) = queue.removeFirst()
            if (depth > 4) continue
            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    queue.add(child to (depth + 1))
                } else if (child.isFile) {
                    val mime = child.type ?: ""
                    val ext = child.name?.substringAfterLast('.', "")?.lowercase() ?: ""
                    if (mime.startsWith("video/") || ext in videoExtensions) {
                        val fileUri = child.uri.toString()
                        val size = child.length().coerceAtLeast(0L)
                        val modifiedSec = child.lastModified() / 1000L
                        val cached = existingSafByUri[fileUri]
                        if (cached != null &&
                            cached.sizeBytes == size &&
                            cached.dateAddedSec == modifiedSec &&
                            size > 0L &&
                            cached.durationMs > 0L
                        ) {
                            items.add(cached)
                        } else {
                            items.add(extractSafVideoMetadata(child, treeUriString, rootName, mime, size, modifiedSec))
                        }
                    }
                }
            }
        }
        return items
    }

    private fun extractSafVideoMetadata(
        file: DocumentFile,
        treeUriString: String,
        rootName: String,
        mime: String,
        size: Long,
        modifiedSec: Long
    ): VideoItem {
        val displayName = file.name ?: "Vídeo"
        var title = displayName.substringBeforeLast('.')
        var durationMs = 0L
        var width = 0
        var height = 0

        val mmr = MediaMetadataRetriever()
        runCatching {
            mmr.setDataSource(context, file.uri)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() }?.let { title = it }
            durationMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            width = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            height = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
        }
        runCatching { mmr.release() }

        return VideoItem(
            id = file.uri.toString().hashCode().toLong(),
            contentUri = file.uri.toString(),
            title = title,
            displayName = displayName,
            durationMs = durationMs,
            sizeBytes = size,
            width = width,
            height = height,
            mimeType = mime.ifBlank { "video/*" },
            folderPath = treeUriString,
            folderName = rootName,
            dateAddedSec = modifiedSec,
            isSafSource = true
        )
    }

    fun isContentUriAccessible(uriString: String): Boolean {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return false
        return runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        }.getOrDefault(false)
    }
}
