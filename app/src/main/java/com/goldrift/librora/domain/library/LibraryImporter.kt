package com.goldrift.librora.domain.library

import android.net.Uri
import androidx.room.withTransaction
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.ContentKey
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LibraryFilename
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.security.Redactor
import com.goldrift.librora.data.download.DocumentProbe
import com.goldrift.librora.data.download.DownloadMimeTypes
import com.goldrift.librora.data.download.FolderCandidate
import com.goldrift.librora.data.download.PickedDocuments
import com.goldrift.librora.data.download.SafeDocumentRequest
import com.goldrift.librora.data.download.SafeDocumentResult
import com.goldrift.librora.data.download.SafeDocumentWriter
import com.goldrift.librora.data.download.documentIdentity
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException

sealed interface ImportOutcome {
    data class Imported(val fileName: String) : ImportOutcome

    data class Linked(val fileName: String) : ImportOutcome

    data class AlreadyHeld(val fileName: String) : ImportOutcome

    data class Refused(val fileName: String, val reason: String) : ImportOutcome
}

fun interface LibraryImport {
    suspend fun import(uri: Uri): ImportOutcome
}

/** Claiming files already in the library folder, for the import scan in the library screen. */
interface FolderClaim {
    suspend fun claimableCandidates(): List<FolderCandidate>

    suspend fun claim(candidate: FolderCandidate): ImportOutcome
}

/**
 * Copies a picked file into the library folder and records it, in the download engine's write
 * order: document first, Room second, cleanup deletions last. No AssetSource row is ever written
 * for an imported file, and no download service or job is started.
 */
class LibraryImporter(
    private val database: LibroraDatabase,
    private val documents: PickedDocuments,
    private val writer: SafeDocumentWriter,
    private val probe: DocumentProbe,
    private val tempFile: () -> File,
    private val now: () -> Long = { System.currentTimeMillis() },
) : LibraryImport, FolderClaim {
    override suspend fun import(uri: Uri): ImportOutcome {
        val fileName = documents.displayName(uri) ?: uri.lastPathSegment ?: "Unknown file"
        val parsed = LibraryFilename.parse(fileName)
            ?: return ImportOutcome.Refused(fileName, "Could not read this file name.")
        val (mediaType, format) = EXTENSION_TYPES[parsed.extension]
            ?: return ImportOutcome.Refused(fileName, "Unsupported file type: .${parsed.extension}")
        val stream = documents.open(uri)
            ?: return ImportOutcome.Refused(fileName, "The picked file could not be opened.")

        var temp: File? = null
        try {
            temp = try {
                tempFile()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                return ImportOutcome.Refused(fileName, "The picked file could not be read.")
            }

            val (md5Hex, count) = try {
                hashStream(stream, temp.outputStream())
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                return ImportOutcome.Refused(fileName, "The picked file could not be read.")
            }

            val key = ContentKey.md5(mediaType, md5Hex)
            val existing = database.assetDao().getByContentKey(key.value)
            if (isLive(existing)) {
                return ImportOutcome.AlreadyHeld(fileName)
            }

            val documentName = LibraryFilename.create(
                author = parsed.author,
                title = parsed.title,
                year = parsed.year,
                extension = parsed.extension,
                hash = md5Hex,
            )
            val writtenUri = when (val result = writer.write(
                temp,
                SafeDocumentRequest(documentName, count, DownloadMimeTypes.of(format)),
            )) {
                is SafeDocumentResult.Written -> result.uri
                is SafeDocumentResult.Failed ->
                    return ImportOutcome.Refused(fileName, Redactor.redactText(result.message))
                is SafeDocumentResult.Revoked ->
                    return ImportOutcome.Refused(fileName, Redactor.redactText(result.message))
            }

            try {
                return recordImport(fileName, parsed, mediaType, format, md5Hex, count, writtenUri, existing)
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                runCatching { writer.delete(writtenUri) }
                return ImportOutcome.Refused(
                    fileName,
                    "The file was saved to the folder but could not be added to the library.",
                )
            }
        } finally {
            runCatching { stream.close() }
            temp?.let { runCatching { it.delete() } }
        }
    }

    override suspend fun claimableCandidates(): List<FolderCandidate> {
        val referenced = referencedDocumentIds()
        return probe.listCandidates()
            .filter { LibraryFilename.carriesHashSuffix(it.displayName) }
            .filter { documentIdentity(it.uri) !in referenced }
            .sortedBy { it.displayName }
    }

    override suspend fun claim(candidate: FolderCandidate): ImportOutcome {
        val fileName = candidate.displayName
        val parsed = LibraryFilename.parse(fileName)
            ?: return ImportOutcome.Refused(fileName, "Could not read this file name.")
        val (mediaType, format) = EXTENSION_TYPES[parsed.extension]
            ?: return ImportOutcome.Refused(fileName, "Unsupported file type: .${parsed.extension}")
        if (parsed.hashFragment == null) {
            return ImportOutcome.Refused(fileName, "The file name hash does not match the file contents.")
        }
        if (documentIdentity(candidate.uri) in referencedDocumentIds()) {
            return ImportOutcome.AlreadyHeld(fileName)
        }
        val stream = documents.open(Uri.parse(candidate.uri))
            ?: return ImportOutcome.Refused(fileName, "The file could not be opened.")
        val (md5Hex, count) = try {
            hashStream(stream, null)
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            return ImportOutcome.Refused(fileName, "The file could not be read.")
        }
        if (parsed.hashFragment != md5Hex.take(8)) {
            return ImportOutcome.Refused(fileName, "The file name hash does not match the file contents.")
        }

        val key = ContentKey.md5(mediaType, md5Hex)
        val existing = database.assetDao().getByContentKey(key.value)
        if (isLive(existing)) {
            return ImportOutcome.AlreadyHeld(fileName)
        }
        return try {
            recordImport(fileName, parsed, mediaType, format, md5Hex, count, candidate.uri, existing)
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            ImportOutcome.Refused(
                fileName,
                "The file was saved to the folder but could not be added to the library.",
            )
        }
    }

    private suspend fun referencedDocumentIds(): Set<String> =
        database.assetDao().getAll().mapNotNull { it.localUri }.map { documentIdentity(it) }.toSet()

    private fun isLive(existing: Asset?): Boolean {
        val existingUri = existing?.localUri ?: return false
        return existing.localState == LocalState.READY && probe.exists(existingUri)
    }

    /** MD5 and byte count in one pass; [output] is the temp file for a picked import, null when claiming in place. */
    private fun hashStream(input: InputStream, output: OutputStream?): Pair<String, Long> {
        val digest = MessageDigest.getInstance("MD5")
        var count = 0L
        try {
            input.use {
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    output?.write(buffer, 0, read)
                    digest.update(buffer, 0, read)
                    count += read
                }
            }
        } finally {
            output?.close()
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) } to count
    }

    private suspend fun recordImport(
        fileName: String,
        parsed: LibraryFilename.ParsedFilename,
        mediaType: MediaType,
        format: AssetFormat,
        md5Hex: String,
        count: Long,
        targetUri: String,
        existing: Asset?,
    ): ImportOutcome {
        if (existing != null) {
            database.withTransaction {
                database.assetDao().update(
                    existing.copy(
                        localUri = targetUri,
                        localState = LocalState.READY,
                        sizeBytes = count,
                        fileMd5 = md5Hex,
                        updatedAt = now(),
                    ),
                )
            }
            return ImportOutcome.Linked(fileName)
        }

        val workId = UUID.randomUUID().toString()
        val createdAt = now()
        database.withTransaction {
            database.workDao().insert(
                Work(
                    id = workId,
                    title = parsed.title,
                    author = parsed.author,
                    year = parsed.year,
                    metadataSource = "IMPORT",
                    createdAt = createdAt,
                    updatedAt = createdAt,
                ),
            )
            database.assetDao().insert(
                Asset(
                    id = UUID.randomUUID().toString(),
                    workId = workId,
                    mediaType = mediaType,
                    format = format,
                    canonicalHashType = HashType.MD5,
                    canonicalHashValue = md5Hex,
                    contentKey = ContentKey.md5(mediaType, md5Hex).value,
                    fileMd5 = md5Hex,
                    sizeBytes = count,
                    localUri = targetUri,
                    localState = LocalState.READY,
                    createdAt = createdAt,
                    updatedAt = createdAt,
                ),
            )
        }
        return ImportOutcome.Imported(fileName)
    }

    private companion object {
        /** The inverse of [DownloadMimeTypes]: every extension the importer accepts. */
        val EXTENSION_TYPES: Map<String, Pair<MediaType, AssetFormat>> = mapOf(
            "epub" to (MediaType.EBOOK to AssetFormat.EPUB),
            "pdf" to (MediaType.EBOOK to AssetFormat.PDF),
            "m4b" to (MediaType.AUDIOBOOK to AssetFormat.M4B),
            "m4a" to (MediaType.AUDIOBOOK to AssetFormat.M4A),
            "mp3" to (MediaType.AUDIOBOOK to AssetFormat.MP3),
            "flac" to (MediaType.AUDIOBOOK to AssetFormat.FLAC),
            "opus" to (MediaType.AUDIOBOOK to AssetFormat.OPUS),
            "ogg" to (MediaType.AUDIOBOOK to AssetFormat.OGG),
            "wav" to (MediaType.AUDIOBOOK to AssetFormat.WAV),
            "aac" to (MediaType.AUDIOBOOK to AssetFormat.AAC),
        )
    }
}
