package com.example.core

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.annotation.VisibleForTesting
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import com.example.domain.repository.SafFolderAccessStatus

enum class SafSourceOrigin {
    SAF_TREE,
    MEDIA_STORE,
    UNKNOWN
}

sealed class SafRegrantOutcome {
    data object NoPermissionPersisted : SafRegrantOutcome()
    data class WrongFolderSelected(
        val expectedTreeUri: String,
        val selectedTreeUri: String
    ) : SafRegrantOutcome()
    data class Recovered(val canonicalTreeUri: String) : SafRegrantOutcome()
}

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

    fun isSameSafTree(firstUriString: String?, secondUriString: String?): Boolean {
        if (firstUriString.isNullOrBlank() || secondUriString.isNullOrBlank()) return false
        val firstTrimmed = firstUriString.trim().trimEnd('/')
        val secondTrimmed = secondUriString.trim().trimEnd('/')
        if (firstTrimmed == secondTrimmed) return true

        val first = runCatching { firstTrimmed.toUri() }.getOrNull() ?: return false
        val second = runCatching { secondTrimmed.toUri() }.getOrNull() ?: return false
        if (first.scheme != second.scheme || first.authority != second.authority) return false

        val firstIsTree = runCatching { DocumentsContract.isTreeUri(first) }.getOrDefault(false)
        val secondIsTree = runCatching { DocumentsContract.isTreeUri(second) }.getOrDefault(false)
        if (firstIsTree && secondIsTree) {
            val firstTreeId = runCatching { DocumentsContract.getTreeDocumentId(first) }.getOrNull()
            val secondTreeId = runCatching { DocumentsContract.getTreeDocumentId(second) }.getOrNull()
            if (!firstTreeId.isNullOrBlank() && !secondTreeId.isNullOrBlank()) {
                return firstTreeId == secondTreeId
            }
        }
        return first == second
    }

    fun releasePersistableReadPermissionIfUnused(
        context: Context,
        uriString: String,
        stillUsedByOtherFeatures: Set<String>
    ): Boolean {
        if (uriString.isBlank() || stillUsedByOtherFeatures.any { isSameSafTree(it, uriString) }) {
            return false
        }
        val uri = runCatching { uriString.toUri() }.getOrNull() ?: return false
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

    fun resolveExpectedTreeUriForVideo(
        videoUriString: String,
        folderPath: String?,
        knownSafTreeUris: Set<String>
    ): String? {
        if (!folderPath.isNullOrBlank()) {
            knownSafTreeUris.firstOrNull { isSameSafTree(it, folderPath) }?.let { return it }
            val folderUri = runCatching { folderPath.toUri() }.getOrNull()
            if (folderUri != null && runCatching { DocumentsContract.isTreeUri(folderUri) }.getOrDefault(false)) {
                return folderPath
            }
        }

        val parsed = runCatching { videoUriString.toUri() }.getOrNull() ?: return null
        if (runCatching { DocumentsContract.isTreeUri(parsed) }.getOrDefault(false)) {
            val treeDocId = runCatching { DocumentsContract.getTreeDocumentId(parsed) }.getOrNull()
            val authority = parsed.authority
            if (!authority.isNullOrBlank() && !treeDocId.isNullOrBlank()) {
                val canonical = runCatching {
                    DocumentsContract.buildTreeDocumentUri(authority, treeDocId).toString()
                }.getOrNull()
                if (!canonical.isNullOrBlank()) {
                    knownSafTreeUris.firstOrNull { isSameSafTree(it, canonical) }?.let { return it }
                    return canonical
                }
            }
        }
        return null
    }

    fun classifyVideoSourceOrigin(
        context: Context,
        videoUriString: String,
        knownSafTreeUris: Set<String>,
        knownFolderPath: String? = null,
        knownIsSafFlag: Boolean? = null
    ): SafSourceOrigin {
        if (knownIsSafFlag == true) return SafSourceOrigin.SAF_TREE
        if (!knownFolderPath.isNullOrBlank() && knownSafTreeUris.any { isSameSafTree(it, knownFolderPath) }) {
            return SafSourceOrigin.SAF_TREE
        }
        val uri = runCatching { videoUriString.toUri() }.getOrNull() ?: return SafSourceOrigin.UNKNOWN
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            return SafSourceOrigin.MEDIA_STORE
        }
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) {
            return SafSourceOrigin.UNKNOWN
        }
        if (uri.authority == MediaStore.AUTHORITY) {
            return SafSourceOrigin.MEDIA_STORE
        }
        if (runCatching { DocumentsContract.isTreeUri(uri) }.getOrDefault(false)) {
            return SafSourceOrigin.SAF_TREE
        }
        if (runCatching { DocumentsContract.isDocumentUri(context, uri) }.getOrDefault(false)) {
            return SafSourceOrigin.SAF_TREE
        }
        val auth = uri.authority
        if (!auth.isNullOrBlank() &&
            knownSafTreeUris.any { tree -> runCatching { tree.toUri().authority == auth }.getOrDefault(false) }
        ) {
            return SafSourceOrigin.SAF_TREE
        }
        return if (knownIsSafFlag == false && knownFolderPath?.isNotBlank() == true) {
            SafSourceOrigin.MEDIA_STORE
        } else {
            SafSourceOrigin.UNKNOWN
        }
    }

    fun inspectSafFoldersAccess(
        context: Context,
        folderUriStrings: Set<String>
    ): List<SafFolderAccessStatus> {
        if (folderUriStrings.isEmpty()) return emptyList()
        return folderUriStrings.map { raw ->
            val parsed = runCatching { raw.toUri() }.getOrNull()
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
