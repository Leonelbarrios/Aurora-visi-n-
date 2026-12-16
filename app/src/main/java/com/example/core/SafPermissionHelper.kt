package com.example.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.VisibleForTesting
import androidx.documentfile.provider.DocumentFile
import com.example.domain.repository.SafFolderAccessStatus

object SafPermissionHelper {

    @VisibleForTesting
    internal var testPersistOverride: ((Uri) -> Boolean?)? = null

    fun hasPersistedReadPermission(context: Context, uri: Uri): Boolean {
        val target = uri.toString()
        return runCatching {
            context.contentResolver.persistedUriPermissions.any { perm ->
                perm.isReadPermission && (perm.uri == uri || perm.uri.toString() == target)
            }
        }.getOrDefault(false)
    }

    fun takePersistableReadPermission(context: Context, uri: Uri): Boolean {
        testPersistOverride?.invoke(uri)?.let { return it }
        val granted = runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }.isSuccess
        return granted && hasPersistedReadPermission(context, uri)
    }

    fun releasePersistableReadPermissionIfUnused(
        context: Context,
        uriString: String,
        stillUsedByOtherFeatures: Set<String>
    ): Boolean {
        if (uriString.isBlank() || uriString in stillUsedByOtherFeatures) {
            return false
        }
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return false
        if (!hasPersistedReadPermission(context, uri)) {
            return false
        }
        return runCatching {
            context.contentResolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }.isSuccess
    }

    fun inspectSafFoldersAccess(
        context: Context,
        folderUriStrings: Set<String>
    ): List<SafFolderAccessStatus> {
        if (folderUriStrings.isEmpty()) return emptyList()
        return folderUriStrings.map { raw ->
            val parsed = runCatching { Uri.parse(raw) }.getOrNull()
            val hasPersisted = parsed != null && hasPersistedReadPermission(context, parsed)
            val doc = parsed?.let { runCatching { DocumentFile.fromTreeUri(context, it) }.getOrNull() }
            val readable = doc != null && doc.exists() && doc.canRead()
            val displayName = doc?.name?.takeIf { it.isNotBlank() }
                ?: parsed?.lastPathSegment
                    ?.substringAfterLast(':')
                    ?.substringAfterLast('/')
                    ?.takeIf { it.isNotBlank() }
                ?: "Carpeta SAF"
            SafFolderAccessStatus(
                treeUri = raw,
                displayName = displayName,
                isAccessible = hasPersisted && readable
            )
        }
    }
}
