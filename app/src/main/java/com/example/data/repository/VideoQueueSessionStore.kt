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

    @VisibleForTesting
    internal var forcePreOreoReplaceForTest: Boolean = false

    @VisibleForTesting
    internal var renameStepOverrideForTest: ((source: File, dest: File) -> Boolean?)? = null

    suspend fun writeSession(
        session: VideoQueueSessionData,
        activeSessionIds: Set<String> = emptySet(),
        activeSessionIdsProvider: (() -> Set<String>)? = null
    ) {
        if (session.sessionId.isBlank() || session.queueUris.isEmpty()) {
            throw IllegalArgumentException("Cannot persist blank or empty playback queue session")
        }
        storeMutex.withLock {
            ensureDirExists()
            recoverOrphanBackupsLocked()
            cleanupOrphanTempFilesLocked()

            val target = sessionFile(session.sessionId)
            val temp = File(sessionsDir, "${safeFileKey(session.sessionId)}.tmp.${System.nanoTime()}")
            writeAtomically(session, temp, target)

            val effectiveActiveIds = activeSessionIdsProvider?.invoke() ?: activeSessionIds
            pruneInactiveSessionsLocked(
                activeSessionIds = effectiveActiveIds,
                protectedSessionIds = setOf(session.sessionId),
                maxInactiveSessions = MAX_INACTIVE_PERSISTED_SESSIONS
            )
        }
    }

    suspend fun writeSessionsIfAbsent(sessions: List<VideoQueueSessionData>) {
        if (sessions.isEmpty()) return
        storeMutex.withLock {
            ensureDirExists()
            recoverOrphanBackupsLocked()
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
            if (!file.exists()) {
                recoverBackupForKeyLocked(safeFileKey(sessionId))
            }
            if (!file.exists() || !file.isFile) return@withLock null
            parseSessionFile(file)
        }
    }

    suspend fun updateSessionProgress(
        sessionId: String,
        currentIndex: Int,
        activeVideoUri: String?,
        positionMs: Long
    ): VideoQueueSessionData? {
        if (sessionId.isBlank()) return null
        return storeMutex.withLock {
            ensureDirExists()
            recoverOrphanBackupsLocked()
            cleanupOrphanTempFilesLocked()
            val file = sessionFile(sessionId)
            if (!file.exists() || !file.isFile) return@withLock null
            val current = parseSessionFile(file) ?: return@withLock null
            val clampedIdx = currentIndex.coerceIn(0, current.queueUris.lastIndex)
            val updated = current.copy(
                currentIndex = clampedIdx,
                activeVideoUri = activeVideoUri?.takeIf { it.isNotBlank() } ?: current.queueUris[clampedIdx],
                positionMs = positionMs.coerceAtLeast(0L),
                updatedAtMs = System.currentTimeMillis()
            )
            val temp = File(sessionsDir, "${safeFileKey(sessionId)}.tmp.${System.nanoTime()}")
            writeAtomically(updated, temp, file)
            updated
        }
    }

    suspend fun deleteSession(sessionId: String) {
        if (sessionId.isBlank()) return
        storeMutex.withLock {
            val key = safeFileKey(sessionId)
            sessionFile(sessionId).delete()
            sessionsDir.listFiles()?.forEach { f ->
                if (f.name.startsWith("$key.tmp") || f.name.startsWith("$key.bak")) {
                    f.delete()
                }
            }
        }
    }

    suspend fun listPersistedSessionIds(): List<String> = storeMutex.withLock {
        if (!sessionsDir.exists()) return@withLock emptyList()
        recoverOrphanBackupsLocked()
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

    private fun recoverOrphanBackupsLocked() {
        val backups = sessionsDir.listFiles()
            ?.filter { it.isFile && it.name.contains(".bak.") }
            .orEmpty()
        for (bak in backups) {
            val key = bak.name.substringBefore(".bak.")
            if (key.isBlank()) {
                bak.delete()
                continue
            }
            val target = File(sessionsDir, "$key.json")
            if (target.exists() && parseSessionFile(target) != null) {
                bak.delete()
            } else {
                val parsedBak = parseSessionFile(bak)
                if (parsedBak != null) {
                    if (bak.renameTo(target) && target.exists()) {
                        bak.delete()
                    } else if (copyAndSync(bak, target) && parseSessionFile(target) != null) {
                        bak.delete()
                    }
                } else {
                    bak.delete()
                }
            }
        }
    }

    private fun recoverBackupForKeyLocked(key: String) {
        val matching = sessionsDir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("$key.bak.") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        val target = File(sessionsDir, "$key.json")
        for (bak in matching) {
            if (!target.exists() && parseSessionFile(bak) != null) {
                if (bak.renameTo(target) || (copyAndSync(bak, target) && parseSessionFile(target) != null)) {
                    bak.delete()
                    break
                }
            } else {
                bak.delete()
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
            writeFailureHook?.invoke(session.sessionId)
            val payload = encodeSession(session).toByteArray(StandardCharsets.UTF_8)
            FileOutputStream(tempFile).use { fos ->
                fos.write(payload)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            replaceTargetFileSafely(
                tempFile = tempFile,
                targetFile = targetFile,
                sessionId = session.sessionId
            )
        } catch (t: Throwable) {
            tempFile.delete()
            if (t is IOException) throw t
            throw IOException("Failed to write queue session ${session.sessionId}", t)
        }
    }

    private fun replaceTargetFileSafely(
        tempFile: File,
        targetFile: File,
        sessionId: String
    ) {
        if (!forcePreOreoReplaceForTest && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (Api26FileMover.moveWithNio(tempFile, targetFile) && targetFile.exists()) {
                return
            }
        }

        // Attempt direct single-call POSIX rename(2) first; leaves existing targetFile intact if refused.
        if (performRename(tempFile, targetFile) && targetFile.exists()) {
            return
        }

        if (!targetFile.exists()) {
            throw IOException("Failed to move temp file into new session $sessionId")
        }

        // Best-effort integrity-first replacement for API 24-25 when direct overwrite fails:
        // create and sync a verified backup BEFORE removing targetFile, with rollback on failure.
        val backupFile = File(sessionsDir, "${safeFileKey(sessionId)}.bak.${System.nanoTime()}")
        val backupCreated = copyAndSync(targetFile, backupFile) && parseSessionFile(backupFile) != null
        if (!backupCreated) {
            backupFile.delete()
            throw IOException("Failed to create safety backup before replacing session $sessionId")
        }

        if (!targetFile.delete()) {
            backupFile.delete()
            throw IOException("Unable to replace existing session $sessionId; original file preserved")
        }

        val replaced = performRename(tempFile, targetFile) && targetFile.exists()
        if (replaced) {
            backupFile.delete()
            return
        }

        // Replacement failed: restore previous valid session from backup before failing.
        val restored = (performRename(backupFile, targetFile) && targetFile.exists()) ||
            (copyAndSync(backupFile, targetFile) && parseSessionFile(targetFile) != null)
        if (restored) {
            backupFile.delete()
        }
        throw IOException("Failed to replace queue session $sessionId; previous valid session restored=$restored")
    }

    private fun performRename(source: File, dest: File): Boolean {
        renameStepOverrideForTest?.invoke(source, dest)?.let { return it }
        return source.renameTo(dest)
    }

    private fun copyAndSync(source: File, dest: File): Boolean {
        return runCatching {
            val bytes = source.readBytes()
            FileOutputStream(dest).use { fos ->
                fos.write(bytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            dest.exists() && dest.length() == bytes.size.toLong()
        }.getOrDefault(false)
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private object Api26FileMover {
        fun moveWithNio(tempFile: File, targetFile: File): Boolean {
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
                }.getOrDefault(false)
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
