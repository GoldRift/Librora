package com.goldrift.librora.data.download

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import com.goldrift.librora.data.settings.LibroraSettings
import kotlinx.coroutines.flow.first

/**
 * The user's library folder. The persisted grant is what survives a reboot, and losing it is the
 * only reason a saved document stops resolving, so nothing may write without asking again.
 */
interface StorageFolder {
    /** The tree URI the user picked, or null before the first pick. */
    suspend fun treeUri(): String?

    /** Takes the persistable grant and stores the URI; false when the provider refuses it. */
    suspend fun remember(treeUri: String): Boolean

    /** True while the stored tree URI still holds a persisted write grant. */
    suspend fun isAccessible(): Boolean
}

class AndroidStorageFolder(
    private val resolver: ContentResolver,
    private val settings: LibroraSettings,
) : StorageFolder {
    override suspend fun treeUri(): String? = settings.downloadFolderUri.first()

    override suspend fun remember(treeUri: String): Boolean {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        return try {
            resolver.takePersistableUriPermission(Uri.parse(treeUri), flags)
            settings.setDownloadFolderUri(treeUri)
            true
        } catch (refused: SecurityException) {
            false
        }
    }

    override suspend fun isAccessible(): Boolean {
        val tree = treeUri() ?: return false
        val uri = Uri.parse(tree)
        return resolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
    }
}
