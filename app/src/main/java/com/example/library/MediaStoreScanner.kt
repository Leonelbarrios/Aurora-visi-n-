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
import com.example.domain.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class MediaStoreScanner(private val context: Context) {

    private val audioExtensions = setOf("mp3", "aac", "m4a", "flac", "ogg", "wav", "opus", "3gp", "amr")

    suspend fun scanAllTracks(
        safFolderUris: Set<String>,
        existingTracks: List<Track> = emptyList(),
        incrementalOnly: Boolean = false
    ): List<Track> = withContext(Dispatchers.IO) {
        val resultMap = LinkedHashMap<String, Track>()

        // 1. Scan MediaStore if audio permission is granted (falls back to accessible cached tracks if revoked)
        if (PermissionHelper.hasAudioPermission(context)) {
            val mediaStoreTracks = queryMediaStore()
            mediaStoreTracks.forEach { resultMap[it.contentUri] = it }
        } else if (incrementalOnly && existingTracks.isNotEmpty()) {
            for (track in existingTracks) {
                if (!track.isSafSource && isContentUriAccessible(track.contentUri)) {
                    resultMap[track.contentUri] = track
                }
            }
        }

        val existingSafByUri = existingTracks
            .filter { it.isSafSource }
            .associateBy { it.contentUri }

        // 3. Scan user-selected SAF folders
        for (treeUriStr in safFolderUris) {
            val safTracks = scanSafTree(treeUriStr, existingSafByUri)
            safTracks.forEach { resultMap.putIfAbsent(it.contentUri, it) }
        }

        deduplicateTracks(resultMap.values.toList())
            .sortedByDescending { it.dateAddedSec }
    }

    @VisibleForTesting
    internal fun deduplicateTracks(tracks: List<Track>): List<Track> {
        if (tracks.size <= 1) return tracks
        val byUri = LinkedHashMap<String, Track>(tracks.size)
        val seenSignatures = HashSet<String>(tracks.size)
        for (track in tracks) {
            if (byUri.containsKey(track.contentUri)) continue
            val sig = trackSignature(track)
            if (sig != null && !seenSignatures.add(sig)) continue
            byUri[track.contentUri] = track
        }
        return byUri.values.toList()
    }

    private fun trackSignature(track: Track): String? {
        if (track.sizeBytes <= 0L || track.durationMs <= 0L) return null
        val title = track.title.trim().lowercase(Locale.ROOT)
        if (title.isBlank() || title == "sin título") return null
        return "$title|${track.durationMs}|${track.sizeBytes}"
    }

    private fun queryMediaStore(): List<Track> {
        val tracks = ArrayList<Track>(128)
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }

        val projection = buildList {
            add(MediaStore.Audio.Media._ID)
            add(MediaStore.Audio.Media.TITLE)
            add(MediaStore.Audio.Media.ARTIST)
            add(MediaStore.Audio.Media.ALBUM)
            add(MediaStore.Audio.Media.ALBUM_ID)
            add(MediaStore.Audio.Media.DURATION)
            add(MediaStore.Audio.Media.DATE_ADDED)
            add(MediaStore.Audio.Media.MIME_TYPE)
            add(MediaStore.Audio.Media.SIZE)
            @Suppress("DEPRECATION")
            add(MediaStore.Audio.Media.DATA)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(MediaStore.Audio.Media.GENRE)
            }
        }.toTypedArray()

        val selection = "(${MediaStore.Audio.Media.IS_MUSIC} != 0 OR " +
            "${MediaStore.Audio.Media.MIME_TYPE} IN ('audio/mpeg','audio/mp4','audio/flac','audio/ogg','audio/aac','audio/opus','audio/x-wav')) " +
            "AND ${MediaStore.Audio.Media.IS_RINGTONE} = 0 " +
            "AND ${MediaStore.Audio.Media.IS_ALARM} = 0 " +
            "AND ${MediaStore.Audio.Media.IS_NOTIFICATION} = 0 " +
            "AND ${MediaStore.Audio.Media.DURATION} >= 5000"
        val sortOrder = "${MediaStore.Audio.Media.DATE_ADDED} DESC"

        runCatching {
            context.contentResolver.query(
                collection,
                projection,
                selection,
                null,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val dateAddedCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                @Suppress("DEPRECATION")
                val dataCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
                val genreCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    cursor.getColumnIndex(MediaStore.Audio.Media.GENRE)
                } else {
                    -1
                }

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val title = cursor.getString(titleCol)?.takeIf { it.isNotBlank() } ?: "Sin título"
                    val rawArtist = cursor.getString(artistCol)
                    val artist = if (rawArtist.isNullOrBlank() || rawArtist == "<unknown>") {
                        "Artista desconocido"
                    } else {
                        rawArtist
                    }
                    val rawAlbum = cursor.getString(albumCol)
                    val album = if (rawAlbum.isNullOrBlank() || rawAlbum == "<unknown>") {
                        "Álbum desconocido"
                    } else {
                        rawAlbum
                    }
                    val albumId = cursor.getLong(albumIdCol)
                    val durationMs = cursor.getLong(durationCol).coerceAtLeast(0L)
                    val dateAdded = cursor.getLong(dateAddedCol).coerceAtLeast(0L)
                    val mimeType = cursor.getString(mimeCol) ?: "audio/*"
                    val sizeBytes = cursor.getLong(sizeCol).coerceAtLeast(0L)
                    val filePath = if (dataCol >= 0) cursor.getString(dataCol) ?: "" else ""
                    val folderFile = if (filePath.isNotBlank()) File(filePath).parentFile else null
                    val folderPath = folderFile?.absolutePath ?: "/Almacenamiento"
                    val folderName = folderFile?.name?.takeIf { it.isNotBlank() } ?: "Música"
                    val genre = if (genreCol >= 0) {
                        cursor.getString(genreCol)?.takeIf { it.isNotBlank() } ?: "General"
                    } else {
                        "General"
                    }

                    val contentUri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        id
                    ).toString()
                    val artworkUri = ContentUris.withAppendedId(
                        Uri.parse("content://media/external/audio/albumart"),
                        albumId
                    ).toString()

                    tracks.add(
                        Track(
                            id = id,
                            contentUri = contentUri,
                            title = title,
                            artist = artist,
                            album = album,
                            albumId = albumId,
                            durationMs = durationMs,
                            folderPath = folderPath,
                            folderName = folderName,
                            genre = genre,
                            dateAddedSec = dateAdded,
                            mimeType = mimeType,
                            sizeBytes = sizeBytes,
                            artworkUri = artworkUri,
                            isSafSource = false
                        )
                    )
                }
            }
        }
        return tracks
    }

    private fun scanSafTree(
        treeUriStr: String,
        existingSafByUri: Map<String, Track>
    ): List<Track> {
        val treeUri = runCatching { Uri.parse(treeUriStr) }.getOrNull() ?: return emptyList()
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return emptyList()
        if (!root.exists() || !root.canRead()) return emptyList()

        val folderName = root.name ?: "Carpeta externa"
        val results = ArrayList<Track>()
        collectDocumentAudio(root, folderName, treeUriStr, existingSafByUri, results, depth = 0)
        return results
    }

    private fun collectDocumentAudio(
        dir: DocumentFile,
        folderName: String,
        treeUriStr: String,
        existingSafByUri: Map<String, Track>,
        out: MutableList<Track>,
        depth: Int
    ) {
        if (depth > 3 || out.size >= 500) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (file in children) {
            if (file.isDirectory) {
                collectDocumentAudio(file, file.name ?: folderName, treeUriStr, existingSafByUri, out, depth + 1)
            } else if (file.isFile) {
                val name = file.name ?: continue
                val ext = name.substringAfterLast('.', "").lowercase()
                val mime = file.type ?: ""
                if (mime.startsWith("audio/") || ext in audioExtensions) {
                    val uriStr = file.uri.toString()
                    val fileSize = file.length()
                    val fileModSec = file.lastModified() / 1000L
                    val cached = existingSafByUri[uriStr]
                    if (cached != null &&
                        cached.sizeBytes == fileSize &&
                        cached.dateAddedSec == fileModSec &&
                        fileSize > 0L &&
                        cached.durationMs > 0L
                    ) {
                        out.add(cached)
                        continue
                    }
                    val meta = extractLightSafMetadata(file.uri, name)
                    out.add(
                        Track(
                            id = uriStr.hashCode().toLong(),
                            contentUri = uriStr,
                            title = meta.title,
                            artist = meta.artist,
                            album = meta.album,
                            albumId = 0L,
                            durationMs = meta.durationMs,
                            folderPath = treeUriStr,
                            folderName = folderName,
                            genre = meta.genre,
                            dateAddedSec = fileModSec,
                            mimeType = mime.ifBlank { "audio/$ext" },
                            sizeBytes = fileSize,
                            artworkUri = null,
                            isSafSource = true
                        )
                    )
                }
            }
        }
    }

    private data class SafMeta(
        val title: String,
        val artist: String,
        val album: String,
        val genre: String,
        val durationMs: Long
    )

    private fun extractLightSafMetadata(uri: Uri, fileName: String): SafMeta {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() }
                ?: fileName.substringBeforeLast('.')
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.takeIf { it.isNotBlank() }
                ?: "Artista desconocido"
            val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                ?.takeIf { it.isNotBlank() }
                ?: "Carpeta local"
            val genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)
                ?.takeIf { it.isNotBlank() }
                ?: "General"
            val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            SafMeta(title, artist, album, genre, dur)
        } catch (_: Exception) {
            SafMeta(
                title = fileName.substringBeforeLast('.'),
                artist = "Artista desconocido",
                album = "Carpeta local",
                genre = "General",
                durationMs = 0L
            )
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun isContentUriAccessible(uriStr: String): Boolean {
        return runCatching {
            context.contentResolver.openAssetFileDescriptor(Uri.parse(uriStr), "r")?.use { true } ?: false
        }.getOrDefault(false)
    }
}
