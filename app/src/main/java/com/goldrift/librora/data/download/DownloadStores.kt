package com.goldrift.librora.data.download

import java.io.File

data class SafeDocumentRequest(
    val fileName: String,
    val sizeBytes: Long,
    val mimeType: String,
)

sealed interface SafeDocumentResult {
    data class Written(val uri: String) : SafeDocumentResult

    data class Failed(val message: String) : SafeDocumentResult

    /**
     * The library folder is gone or its grant was revoked, so no document can be written. It is a
     * separate result because a retry cannot help: the assets it holds are missing, not failed.
     */
    data class Revoked(val message: String) : SafeDocumentResult
}

/**
 * Copies a finished `.part` into the user's chosen SAF folder. The engine keeps the write order:
 * document first, then the Room commit, then the `.part` goes away.
 */
interface SafeDocumentWriter {
    suspend fun write(source: File, request: SafeDocumentRequest): SafeDocumentResult

    /** Removes a document the library never learned about. */
    suspend fun delete(uri: String): Boolean
}

/** A file at the root of the user's folder whose name the library itself produced. */
data class FolderCandidate(
    val uri: String,
    val displayName: String,
    val sizeBytes: Long,
)

/**
 * What the library can see of the user's folder. These calls only read: writing and deleting a
 * document belongs to [SafeDocumentWriter].
 */
interface DocumentProbe {
    /** Whether a document the library already recorded still exists in the user's folder. */
    fun exists(uri: String): Boolean

    /**
     * The documents in the folder that carry the library filename suffix, so startup
     * reconciliation can find an orphan it wrote and never touches a file the user keeps there.
     */
    suspend fun list(): List<String>

    /**
     * The library-named files at the folder root with their sizes, for import scanning. Folder
     * root only: subfolders are never entered. The default lists nothing, for probes that cannot
     * see sizes.
     */
    suspend fun listCandidates(): List<FolderCandidate> = emptyList()
}

/** Free bytes on the volume behind the app-private `.part` files. */
fun interface FreeSpaceProbe {
    fun availableBytes(): Long
}

/**
 * Whether the current connection may serve a download. The Wi-Fi-only setting lives in the
 * implementation, so the engine only sees the verdict.
 */
fun interface NetworkPolicy {
    fun isWifi(): Boolean
}
