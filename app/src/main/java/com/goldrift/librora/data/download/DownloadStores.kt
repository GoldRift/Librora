package com.goldrift.librora.data.download

import java.io.File

data class SafeDocumentRequest(
    val fileName: String,
    val sizeBytes: Long,
)

sealed interface SafeDocumentResult {
    data class Written(val uri: String) : SafeDocumentResult

    data class Failed(val message: String) : SafeDocumentResult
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
