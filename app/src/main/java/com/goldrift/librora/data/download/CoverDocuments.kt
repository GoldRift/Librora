package com.goldrift.librora.data.download

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The `covers/` subfolder of the library tree. It is queried directly rather than through
 * [AndroidSafeDocumentWriter.list], which lists the root only and only names carrying the
 * library hash suffix, so this subfolder never looks like library content.
 */
class AndroidCoverDocumentStore(
    private val resolver: ContentResolver,
    private val folder: StorageFolder,
) : CoverDocumentStore {
    override suspend fun listCovers(): List<CoverDocument> = withContext(Dispatchers.IO) {
        val tree = accessibleTree() ?: return@withContext emptyList()
        val coversId = coversDirectoryId(tree) ?: return@withContext emptyList()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, coversId)
        runCatching {
            val covers = mutableListOf<CoverDocument>()
            resolver.query(children, CHILD_COLUMNS, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val name = cursor.getString(NAME_COLUMN) ?: continue
                    val id = cursor.getString(ID_COLUMN) ?: continue
                    covers += CoverDocument(
                        name,
                        DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(),
                    )
                }
            }
            covers
        }.getOrElse { emptyList() }
    }

    override suspend fun createCover(name: String, mimeType: String): String? =
        withContext(Dispatchers.IO) {
            val tree = accessibleTree() ?: return@withContext null
            val coversId = coversDirectoryId(tree) ?: run {
                val parent = DocumentsContract.buildDocumentUriUsingTree(
                    tree,
                    DocumentsContract.getTreeDocumentId(tree),
                )
                val created = try {
                    DocumentsContract.createDocument(
                        resolver,
                        parent,
                        DocumentsContract.Document.MIME_TYPE_DIR,
                        COVERS_DIRECTORY,
                    )
                } catch (failure: RuntimeException) {
                    null
                } ?: return@withContext null
                DocumentsContract.getDocumentId(created)
            }
            val covers = DocumentsContract.buildDocumentUriUsingTree(tree, coversId)
            try {
                DocumentsContract.createDocument(resolver, covers, mimeType, name)?.toString()
            } catch (failure: RuntimeException) {
                null
            }
        }

    override suspend fun writeCover(uri: String, body: InputStream): Boolean =
        withContext(Dispatchers.IO) {
            val output = resolver.openOutputStream(Uri.parse(uri)) ?: return@withContext false
            output.use { sink -> body.copyTo(sink) }
            true
        }

    override suspend fun deleteCover(uri: String): Boolean = withContext(Dispatchers.IO) {
        runCatching { DocumentsContract.deleteDocument(resolver, Uri.parse(uri)) }
            .getOrDefault(false)
    }

    private suspend fun accessibleTree(): Uri? {
        val tree = folder.treeUri() ?: return null
        if (!folder.isAccessible()) return null
        return Uri.parse(tree)
    }

    private fun coversDirectoryId(tree: Uri): String? {
        val root = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, root)
        return runCatching {
            var found: String? = null
            resolver.query(children, CHILD_COLUMNS, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val name = cursor.getString(NAME_COLUMN)
                    val mime = cursor.getString(MIME_COLUMN)
                    if (name == COVERS_DIRECTORY &&
                        mime == DocumentsContract.Document.MIME_TYPE_DIR
                    ) {
                        found = cursor.getString(ID_COLUMN)
                        break
                    }
                }
            }
            found
        }.getOrNull()
    }

    private companion object {
        const val COVERS_DIRECTORY = "covers"
        const val ID_COLUMN = 0
        const val NAME_COLUMN = 1
        const val MIME_COLUMN = 2
        val CHILD_COLUMNS = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
    }
}
