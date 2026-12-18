package com.example.lyrics

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.util.LruCache
import androidx.documentfile.provider.DocumentFile
import com.example.domain.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Local-only offline lyrics repository with bounded LRU cache (max 20 docs) for 2 GB RAM devices.
 * Resolution order (zero recursive storage scans, zero network calls):
 * 1. User-selected manual .lrc URI (if mapped in preferences)
 * 2. Companion .lrc file alongside the audio file (real file path OR single-level SAF sibling lookup)
 * 3. Embedded header lyrics (ID3v2 USLT/ULT, FLAC Vorbis LYRICS, MP4 ©lyr)
 * 4. Honest empty state (`LyricsDocument.empty()`)
 */
class OfflineLyricsRepository(private val context: Context) {

    private val cache = LruCache<String, LyricsDocument>(MAX_CACHED_DOCS)

    suspend fun loadLyricsForTrack(
        track: Track,
        manualLrcUri: String? = null
    ): LyricsDocument = withContext(Dispatchers.IO) {
        val cacheKey = "${track.contentUri}|${manualLrcUri.orEmpty()}"
        cache.get(cacheKey)?.let { return@withContext it }

        val resolved = resolveUncached(track, manualLrcUri)
        cache.put(cacheKey, resolved)
        resolved
    }

    fun peekCachedLyrics(trackUri: String, manualLrcUri: String? = null): LyricsDocument? {
        return cache.get("$trackUri|${manualLrcUri.orEmpty()}")
    }

    fun invalidateTrack(trackUri: String) {
        val snapshot = cache.snapshot()
        for (key in snapshot.keys) {
            if (key.startsWith("$trackUri|")) {
                cache.remove(key)
            }
        }
    }

    fun clearCache() {
        cache.evictAll()
    }

    private fun resolveUncached(track: Track, manualLrcUri: String?): LyricsDocument {
        // 1. User-attached manual .lrc file (via OpenDocument zero-permission picker)
        if (!manualLrcUri.isNullOrBlank()) {
            readTextFromUri(manualLrcUri)?.let { text ->
                val doc = LrcParser.parse(
                    rawText = text,
                    sourceType = LyricsSourceType.MANUAL_LRC,
                    sourceLabel = LyricsSourceType.MANUAL_LRC.displayLabel
                )
                if (!doc.isEmpty || doc.errorNote != null) return doc
            }
        }

        // 2. Sidecar .lrc in same physical folder (never treat content:// as a physical path)
        if (!track.isSafSource && track.folderPath.isNotBlank() && !track.folderPath.startsWith("content://")) {
            findSidecarFileInFolder(track)?.let { lrcFile ->
                val bytes = runCatching { lrcFile.readBytes() }.getOrNull()
                if (bytes != null && bytes.isNotEmpty()) {
                    val isPlain = lrcFile.extension.equals("txt", ignoreCase = true)
                    return LrcParser.parse(
                        rawText = LrcParser.decodeTextSafely(bytes),
                        sourceType = if (isPlain) LyricsSourceType.PLAIN_FILE else LyricsSourceType.EXTERNAL_LRC,
                        sourceLabel = lrcFile.name
                    )
                }
            }
        }

        // 3. Single-level SAF sibling lookup inside the authorized tree URI (no recursion)
        if (track.isSafSource && track.folderPath.startsWith("content://")) {
            findSidecarInSafTree(track)?.let { (label, text, isPlain) ->
                return LrcParser.parse(
                    rawText = text,
                    sourceType = if (isPlain) LyricsSourceType.PLAIN_FILE else LyricsSourceType.EXTERNAL_LRC,
                    sourceLabel = label
                )
            }
        }

        // 4. Embedded metadata tags (USLT / Vorbis LYRICS / MP4 ©lyr) with bounded read
        val embedded = runCatching {
            val uri = Uri.parse(track.contentUri)
            context.contentResolver.openInputStream(uri)?.use { stream ->
                EmbeddedLyricsReader.readFromStream(stream)
            }
        }.getOrNull()

        if (embedded != null && embedded.text.isNotBlank()) {
            return LrcParser.parse(
                rawText = embedded.text,
                sourceType = embedded.sourceType,
                sourceLabel = embedded.sourceType.displayLabel
            )
        }

        return LyricsDocument.empty()
    }

    private fun findSidecarFileInFolder(track: Track): File? {
        val dir = File(track.folderPath)
        if (!dir.exists() || !dir.isDirectory || !dir.canRead()) return null

        val candidateBaseNames = LinkedHashSet<String>()
        // Query exact DISPLAY_NAME from MediaStore when possible (fast single-row query)
        if (track.contentUri.startsWith("content://")) {
            runCatching {
                context.contentResolver.query(
                    Uri.parse(track.contentUri),
                    arrayOf(MediaStore.Audio.Media.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val displayName = cursor.getString(0)?.trim().orEmpty()
                        if (displayName.isNotEmpty()) {
                            candidateBaseNames.add(displayName.substringBeforeLast('.'))
                        }
                    }
                }
            }
        }
        val cleanTitle = track.title.trim()
        if (cleanTitle.isNotEmpty() && !cleanTitle.equals("Sin título", ignoreCase = true)) {
            candidateBaseNames.add(cleanTitle)
            val cleanArtist = track.artist.trim()
            if (cleanArtist.isNotEmpty() && !cleanArtist.equals("Artista desconocido", ignoreCase = true)) {
                candidateBaseNames.add("$cleanArtist - $cleanTitle")
            }
        }

        for (base in candidateBaseNames) {
            for (ext in SIDECAR_EXTENSIONS) {
                val direct = File(dir, "$base.$ext")
                if (direct.isFile && direct.canRead() && direct.length() in 1..LrcParser.MAX_LYRICS_BYTES) {
                    return direct
                }
            }
        }
        return null
    }

    private fun findSidecarInSafTree(track: Track): Triple<String, String, Boolean>? {
        val treeUri = runCatching { Uri.parse(track.folderPath) }.getOrNull() ?: return null
        val dir = DocumentFile.fromTreeUri(context, treeUri) ?: return null
        if (!dir.exists() || !dir.canRead()) return null

        val audioDoc = runCatching { DocumentFile.fromSingleUri(context, Uri.parse(track.contentUri)) }.getOrNull()
        val baseNames = LinkedHashSet<String>()
        audioDoc?.name?.substringBeforeLast('.')?.trim()?.takeIf { it.isNotEmpty() }?.let { baseNames.add(it) }
        track.title.trim().takeIf { it.isNotEmpty() }?.let { baseNames.add(it) }
        if (baseNames.isEmpty()) return null

        val wantedLower = baseNames.flatMap { base ->
            SIDECAR_EXTENSIONS.map { ext -> "$base.$ext".lowercase() }
        }.toSet()

        val children = runCatching { dir.listFiles() }.getOrNull() ?: return null
        for (child in children) {
            if (!child.isFile) continue
            val name = child.name ?: continue
            if (name.lowercase() in wantedLower && child.length() in 1..LrcParser.MAX_LYRICS_BYTES) {
                val text = readTextFromUri(child.uri.toString()) ?: continue
                val isPlain = name.lowercase().endsWith(".txt")
                return Triple(name, text, isPlain)
            }
        }
        return null
    }

    private fun readTextFromUri(uriStr: String): String? {
        return runCatching {
            val uri = Uri.parse(uriStr)
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val buffer = ByteArray(8 * 1024)
                val out = java.io.ByteArrayOutputStream()
                var total = 0
                while (total < LrcParser.MAX_LYRICS_BYTES) {
                    val read = stream.read(buffer, 0, minOf(buffer.size, LrcParser.MAX_LYRICS_BYTES - total))
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    total += read
                }
                LrcParser.decodeTextSafely(out.toByteArray())
            }
        }.getOrNull()
    }

    companion object {
        private const val MAX_CACHED_DOCS = 20
        private val SIDECAR_EXTENSIONS = listOf("lrc", "txt")
    }
}
