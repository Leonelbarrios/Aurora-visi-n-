package com.example.data.repository

import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import com.example.domain.repository.VideoQueueSessionData
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Isolated per-session atomic file storage for video playback queues.
 * Keeps large URI lists out of the global ProtoDataStore preferences file.
 */
class VideoQueueSessionStore(
    private val sessionsDir: File
) {
    constructor(context: Context) : this(
        File(context.noBackupFilesDir ?: context.filesDir, SESSIONS_DIR_NAME)
    )

    private val storeMutex = Mutex()

    @VisibleForTesting
    internal var writeFailureHook: ((String) -> Unit)? = null

    suspend fun writeSession(
        session: VideoQueueSessionData,
        activeSessionIds: Set<String> = emptySet()
    ) {
        if (session.sessionId.isBlank() || session.queueUris.isEmpty()) {
            throw IllegalArgumentException("Cannot persist blank or empty playback queue session")
        }
        storeMutex.withLock {
            writeFailureHook?.invoke(session.sessionId)
            ensureDirExists()
            cleanupOrphanTempFilesLocked()

            val target = sessionFile(session.sessionId)
            val temp = File(sessionsDir, "${safeFileKey(session.sessionId)}.tmp.${System.nanoTime()}")
            writeAtomically(session, temp, target)

            pruneInactiveSessionsLocked(
                activeSessionIds = activeSessionIds,
                protectedSessionIds = setOf(session.sessionId),
                maxInactiveSessions = MAX_INACTIVE_PERSISTED_SESSIONS
            )
        }
    }

    suspend fun writeSessionsIfAbsent(sessions: List<VideoQueueSessionData>) {
        if (sessions.isEmpty()) return
        storeMutex.withLock {
            ensureDirExists()
            cleanupOrphanTempFilesLocked()
            for (session in sessions) {
                if (session.sessionId.isBlank() || session.queueUris.isEmpty()) continue
                val target = sessionFile(session.sessionId)
                if (!target.exists()) {
                    val temp = File(sessionsDir, "${safeFileKey(session.sessionId)}.tmp.${System.nanoTime()}")
                    writeAtomically(session, temp, target)
                }
            }
        }
    }

    suspend fun readSession(sessionId: String): VideoQueueSessionData? {
        if (sessionId.isBlank()) return null
        return storeMutex.withLock {
            val file = sessionFile(sessionId)
            if (!file.exists() || !file.isFile) return@withLock null
            parseSessionFile(file)
        }
    }

    suspend fun updateSessionProgress(
        sessionId: String,
        currentIndex: Int,
        activeVideoUri: String?,
        positionMs: Long
    ) {
        if (sessionId.isBlank()) return
        storeMutex.withLock {
            val file = sessionFile(sessionId)
            if (!file.exists() || !file.isFile) return@withLock
            val current = parseSessionFile(file) ?: return@withLock
            val clampedIdx = currentIndex.coerceIn(0, current.queueUris.lastIndex)
            val updated = current.copy(
                currentIndex = clampedIdx,
                activeVideoUri = activeVideoUri?.takeIf { it.isNotBlank() } ?: current.queueUris[clampedIdx],
                positionMs = positionMs.coerceAtLeast(0L),
                updatedAtMs = System.currentTimeMillis()
            )
            val temp = File(sessionsDir, "${safeFileKey(sessionId)}.tmp.${System.nanoTime()}")
            writeAtomically(updated, temp, file)
        }
    }

    suspend fun deleteSession(sessionId: String) {
        if (sessionId.isBlank()) return
        storeMutex.withLock {
            val key = safeFileKey(sessionId)
            sessionFile(sessionId).delete()
            sessionsDir.listFiles()?.forEach { f ->
                if (f.name.startsWith("$key.tmp")) {
                    f.delete()
                }
            }
        }
    }

    suspend fun listPersistedSessionIds(): List<String> = storeMutex.withLock {
        if (!sessionsDir.exists()) return@withLock emptyList()
        sessionsDir.listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.name.endsWith(".json") }
            ?.mapNotNull { parseSessionFile(it)?.sessionId }
            ?.toList()
            .orEmpty()
    }

    suspend fun estimateTotalStorageBytes(): Long = storeMutex.withLock {
        if (!sessionsDir.exists()) return@withLock 0L
        sessionsDir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
    }

    private fun ensureDirExists() {
        if (!sessionsDir.exists() && !sessionsDir.mkdirs()) {
            throw IOException("Unable to create video sessions directory: ${sessionsDir.absolutePath}")
        }
    }

    private fun cleanupOrphanTempFilesLocked() {
        sessionsDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.contains(".tmp")) {
                file.delete()
            }
        }
    }

    private fun pruneInactiveSessionsLocked(
        activeSessionIds: Set<String>,
        protectedSessionIds: Set<String>,
        maxInactiveSessions: Int
    ) {
        val files = sessionsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".json") }
            ?: return

        var totalInactive = 0
        val deletableInactive = ArrayList<Pair<File, Long>>()
        for (file in files) {
            val parsed = parseSessionFile(file)
            if (parsed == null) {
                file.delete()
                continue
            }
            if (parsed.sessionId !in activeSessionIds) {
                totalInactive++
                if (parsed.sessionId !in protectedSessionIds) {
                    deletableInactive.add(file to parsed.updatedAtMs)
                }
            }
        }
        val excess = totalInactive - maxInactiveSessions
        if (excess > 0 && deletableInactive.isNotEmpty()) {
            deletableInactive.sortBy { it.second }
            val toDelete = minOf(excess, deletableInactive.size)
            for (i in 0 until toDelete) {
                deletableInactive[i].first.delete()
            }
        }
    }

    private fun writeAtomically(
        session: VideoQueueSessionData,
        tempFile: File,
        targetFile: File
    ) {
        try {
            val payload = encodeSession(session).toByteArray(StandardCharsets.UTF_8)
            FileOutputStream(tempFile).use { fos ->
                fos.write(payload)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            val moved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Api26FileMover.moveAtomically(tempFile, targetFile)
            } else {
                // POSIX rename(2) within the same directory replaces targetFile atomically on ext4/f2fs
                tempFile.renameTo(targetFile) || run {
                    if (targetFile.exists()) targetFile.delete()
                    tempFile.renameTo(targetFile)
                }
            }
            if (!moved || !targetFile.exists()) {
                throw IOException("Atomic move failed for session ${session.sessionId}")
            }
        } catch (t: Throwable) {
            tempFile.delete()
            if (t is IOException) throw t
            throw IOException("Failed to write queue session ${session.sessionId}", t)
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private object Api26FileMover {
        fun moveAtomically(tempFile: File, targetFile: File): Boolean {
            return runCatching {
                Files.move(
                    tempFile.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
                true
            }.getOrElse {
                runCatching {
                    Files.move(
                        tempFile.toPath(),
                        targetFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING
                    )
                    true
                }.getOrElse {
                    tempFile.renameTo(targetFile) || run {
                        if (targetFile.exists()) targetFile.delete()
                        tempFile.renameTo(targetFile)
                    }
                }
            }
        }
    }

    private fun encodeSession(session: VideoQueueSessionData): String {
        val urisArr = JSONArray()
        for (uri in session.queueUris) {
            urisArr.put(uri)
        }
        return JSONObject().apply {
            put("id", session.sessionId)
            put("uris", urisArr)
            put("initialIndex", session.initialIndex)
            put("currentIndex", session.currentIndex)
            if (!session.activeVideoUri.isNullOrBlank()) {
                put("activeUri", session.activeVideoUri)
            }
            put("positionMs", session.positionMs)
            put("updatedAtMs", session.updatedAtMs)
        }.toString()
    }

    private fun parseSessionFile(file: File): VideoQueueSessionData? {
        return runCatching {
            val text = file.readText(StandardCharsets.UTF_8)
            val obj = JSONObject(text)
            val id = obj.optString("id")
            if (id.isBlank()) return@runCatching null
            val arr = obj.optJSONArray("uris") ?: return@runCatching null
            val uris = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val u = arr.optString(i)
                if (u.isNotBlank()) uris.add(u)
            }
            if (uris.isEmpty()) return@runCatching null
            val initialIdx = obj.optInt("initialIndex", 0).coerceIn(0, uris.lastIndex)
            val currentIdx = obj.optInt("currentIndex", initialIdx).coerceIn(0, uris.lastIndex)
            val activeUri = obj.optString("activeUri").takeIf { it.isNotBlank() } ?: uris[currentIdx]
            val positionMs = obj.optLong("positionMs", 0L).coerceAtLeast(0L)
            val updatedAtMs = obj.optLong("updatedAtMs", file.lastModified())
            VideoQueueSessionData(
                sessionId = id,
                queueUris = uris,
                initialIndex = initialIdx,
                currentIndex = currentIdx,
                activeVideoUri = activeUri,
                positionMs = positionMs,
                updatedAtMs = updatedAtMs
            )
        }.getOrNull()
    }

    private fun sessionFile(sessionId: String): File =
        File(sessionsDir, "${safeFileKey(sessionId)}.json")

    private fun safeFileKey(sessionId: String): String =
        sessionId.replace(Regex("[^A-Za-z0-9_-]"), "_")

    companion object {
        private const val SESSIONS_DIR_NAME = "aurora_video_sessions"
        internal const val MAX_INACTIVE_PERSISTED_SESSIONS = 4
    }
}
