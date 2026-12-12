package com.goldrift.librora.data.download

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.LibraryFilename
import com.goldrift.librora.core.security.Redactor
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The mime type the user's folder stores for each format the library can hold. */
object DownloadMimeTypes {
    fun of(format: AssetFormat): String = when (format) {
        AssetFormat.EPUB -> "application/epub+zip"
        AssetFormat.PDF -> "application/pdf"
        AssetFormat.M4B, AssetFormat.M4A -> "audio/mp4"
        AssetFormat.MP3 -> "audio/mpeg"
        AssetFormat.FLAC -> "audio/flac"
        AssetFormat.OPUS, AssetFormat.OGG -> "audio/ogg"
        AssetFormat.WAV -> "audio/wav"
        AssetFormat.AAC -> "audio/aac"
    }

    /** Every extension a document of [mimeType] may carry; a name outside this set is a lie. */
    fun extensionsOf(mimeType: String): Set<String> = when (mimeType.lowercase(Locale.ROOT)) {
        "application/epub+zip" -> setOf("epub")
        "application/pdf" -> setOf("pdf")
        "audio/mp4" -> setOf("m4b", "m4a")
        "audio/mpeg" -> setOf("mp3")
        "audio/flac", "audio/x-flac" -> setOf("flac")
        "audio/ogg" -> setOf("opus", "ogg")
        "audio/wav", "audio/x-wav" -> setOf("wav")
        "audio/aac" -> setOf("aac")
        else -> emptySet()
    }
}

/**
 * The trust boundary in front of the user's folder. The engine's name is not trusted here: a name
 * that could leave the tree, hide a segment, or claim a type it cannot have is refused before any
 * document is created, so the download layer cannot write outside the folder it was granted.
 */
object SafeDocumentName {
    fun validate(fileName: String, mimeType: String): String? {
        val name = fileName.trim()
        if (name.isEmpty()) return null
        if (name.any { it == '/' || it == '\\' || it == NUL || it.code < SPACE }) return null
        if (name.contains("..")) return null
        val extension = name.substringAfterLast('.', missingDelimiterValue = "")
        val stem = name.substringBeforeLast('.', missingDelimiterValue = "").trim()
        if (stem.isEmpty() || extension.isEmpty()) return null
        if (extension != extension.lowercase(Locale.ROOT)) return null
        if (!EXTENSION_PATTERN.matches(extension)) return null
        if (extension !in DownloadMimeTypes.extensionsOf(mimeType)) return null
        return name
    }

    private const val NUL = '\u0000'
    private const val SPACE = 0x20

    private val EXTENSION_PATTERN = Regex("^[a-z0-9]+$")
}

/**
 * Writes the finished `.part` into the persisted SAF tree with [DocumentsContract], so no extra
 * dependency is needed. The engine keeps the write order: this document first, then the Room
 * commit, and a [delete] if that commit fails.
 */
class AndroidSafeDocumentWriter(
    private val resolver: ContentResolver,
    private val folder: StorageFolder,
) : SafeDocumentWriter, DocumentProbe {
    override suspend fun write(source: File, request: SafeDocumentRequest): SafeDocumentResult =
        withContext(Dispatchers.IO) {
            val tree = folder.treeUri()
                ?: return@withContext SafeDocumentResult.Revoked(
                    Redactor.redactText(FOLDER_UNAVAILABLE),
                )
            // A grant can be revoked between two downloads, so accessibility is asked every time.
            if (!folder.isAccessible()) {
                return@withContext SafeDocumentResult.Revoked(
                    Redactor.redactText(FOLDER_UNAVAILABLE),
                )
            }
            val name = SafeDocumentName.validate(request.fileName, request.mimeType)
                ?: return@withContext SafeDocumentResult.Failed(Redactor.redactText(UNSAFE_NAME))
            val treeUri = Uri.parse(tree)
            val parent = DocumentsContract.buildDocumentUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri),
            )
            val document = try {
                DocumentsContract.createDocument(resolver, parent, request.mimeType, name)
            } catch (failure: RuntimeException) {
                null
            } ?: return@withContext SafeDocumentResult.Failed(Redactor.redactText(CREATE_FAILED))

            try {
                val output = resolver.openOutputStream(document)
                    ?: throw IOException("The library folder did not open the new document")
                output.use { sink -> source.inputStream().use { it.copyTo(sink) } }
            } catch (failure: IOException) {
                // A half-written document is an orphan the library never learns about.
                runCatching { DocumentsContract.deleteDocument(resolver, document) }
                return@withContext SafeDocumentResult.Failed(Redactor.redactText(WRITE_FAILED))
            }
            SafeDocumentResult.Written(document.toString())
        }

    override suspend fun delete(uri: String): Boolean = withContext(Dispatchers.IO) {
        runCatching { DocumentsContract.deleteDocument(resolver, Uri.parse(uri)) }.getOrDefault(false)
    }

    override fun exists(uri: String): Boolean = runCatching {
        resolver.query(
            Uri.parse(uri),
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
            null,
            null,
            null,
        )?.use { it.moveToFirst() } ?: false
    }.getOrDefault(false)

    /**
     * Child query of the tree root. The display name is the safety gate: a document whose name does
     * not carry the library suffix is not this app's, so it is never listed and never deleted. A
     * revoked or unreadable folder lists nothing, so no cleanup runs against it.
     */
    override suspend fun list(): List<String> = listCandidates().map { it.uri }

    override suspend fun listCandidates(): List<FolderCandidate> = withContext(Dispatchers.IO) {
        val tree = folder.treeUri() ?: return@withContext emptyList()
        if (!folder.isAccessible()) return@withContext emptyList()
        val treeUri = Uri.parse(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri),
        )
        runCatching {
            val candidates = mutableListOf<FolderCandidate>()
            resolver.query(children, LIST_COLUMNS, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    // Root only: this is the tree root's child query, so a subfolder such as
                    // covers/ stays invisible and directories are never candidates.
                    if (cursor.getString(MIME_TYPE_COLUMN) ==
                        DocumentsContract.Document.MIME_TYPE_DIR
                    ) {
                        continue
                    }
                    val name = cursor.getString(NAME_COLUMN) ?: continue
                    if (!LibraryFilename.carriesHashSuffix(name)) continue
                    val id = cursor.getString(ID_COLUMN) ?: continue
                    val sizeBytes = if (cursor.isNull(SIZE_COLUMN)) {
                        0L
                    } else {
                        cursor.getLong(SIZE_COLUMN).coerceAtLeast(0L)
                    }
                    candidates += FolderCandidate(
                        uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id).toString(),
                        displayName = name,
                        sizeBytes = sizeBytes,
                    )
                }
            }
            candidates
        }.getOrElse { emptyList() }
    }

    private companion object {
        val LIST_COLUMNS = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        const val ID_COLUMN = 0
        const val NAME_COLUMN = 1
        const val MIME_TYPE_COLUMN = 2
        const val SIZE_COLUMN = 3

        const val FOLDER_UNAVAILABLE =
            "The library folder is not available. Choose it again in Settings."
        const val UNSAFE_NAME = "The library file name is not safe to save."
        const val CREATE_FAILED = "The library folder refused a new file."
        const val WRITE_FAILED = "The file could not be written to the library folder."
    }
}
