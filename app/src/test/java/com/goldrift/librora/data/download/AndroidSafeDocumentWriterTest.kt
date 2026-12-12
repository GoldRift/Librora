package com.goldrift.librora.data.download

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AndroidSafeDocumentWriterTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val request = SafeDocumentRequest(
        fileName = "Frank Herbert - Dune (1965) [8982350c].epub",
        sizeBytes = 35L,
        mimeType = "application/epub+zip",
    )

    @Test
    fun aMissingTreeUriIsRevokedNotAGenericFailure() = runTest {
        val writer = writer(FakeStorageFolder(tree = null, accessible = false))

        assertEquals(
            SafeDocumentResult.Revoked(FOLDER_UNAVAILABLE),
            writer.write(source(), request),
        )
    }

    @Test
    fun aRevokedGrantIsRevokedEvenWhenTheUriIsRemembered() = runTest {
        val writer = writer(FakeStorageFolder(tree = TREE, accessible = false))

        assertEquals(
            SafeDocumentResult.Revoked(FOLDER_UNAVAILABLE),
            writer.write(source(), request),
        )
    }

    @Test
    fun anUnsafeNameNeverReachesTheFolder() = runTest {
        val writer = writer(FakeStorageFolder(tree = TREE, accessible = true))

        assertEquals(
            SafeDocumentResult.Failed("The library file name is not safe to save."),
            writer.write(source(), request.copy(fileName = "../../Dune.epub")),
        )
        assertEquals(
            SafeDocumentResult.Failed("The library file name is not safe to save."),
            writer.write(source(), request.copy(mimeType = "audio/mp4")),
        )
    }

    @Test
    fun aDocumentTheFolderNoLongerHoldsDoesNotExist() {
        val writer = writer(FakeStorageFolder(tree = TREE, accessible = true))

        assertFalse(writer.exists("$DOCUMENT_PREFIX/primary%3ABooks%2FDune.epub"))
    }

    @Test
    fun deletingADocumentThatIsGoneReportsFailureInsteadOfThrowing() = runTest {
        val writer = writer(FakeStorageFolder(tree = TREE, accessible = true))

        assertFalse(writer.delete("$DOCUMENT_PREFIX/primary%3ABooks%2FDune.epub"))
    }

    @Test
    fun listReportsOnlyTheDocumentsTheLibraryNamingProduced() = runTest {
        ShadowContentResolver.registerProviderInternal(
            AUTHORITY,
            FakeDocumentsProvider(
                listOf(
                    LIBRARY_DOCUMENT_ID to LIBRARY_DOCUMENT_NAME,
                    // The user's own book, in the same folder, must never be a cleanup candidate.
                    "primary:Books/Dune.epub" to "Dune.epub",
                ),
            ),
        )

        val listed = writer(FakeStorageFolder(tree = TREE, accessible = true)).list()

        assertEquals(listOf(LIBRARY_DOCUMENT_URI), listed)
    }

    @Test
    fun listCandidatesReportsOnlyLibraryFilesAtTheFolderRoot() = runTest {
        ShadowContentResolver.registerProviderInternal(
            AUTHORITY,
            FakeDocumentsProvider(
                listOf(
                    LIBRARY_DOCUMENT_ID to LIBRARY_DOCUMENT_NAME,
                    "primary:Books/Dune.epub" to "Dune.epub",
                    "primary:Books/covers" to "covers",
                    "primary:Books/suffix-dir" to
                        "Frank Herbert - Dune (1965) [8982350c].epub",
                ),
                sizes = mapOf(LIBRARY_DOCUMENT_ID to 1234L),
                directoryIds = setOf(
                    "primary:Books/covers",
                    "primary:Books/suffix-dir",
                ),
            ),
        )

        val candidates = writer(FakeStorageFolder(tree = TREE, accessible = true)).listCandidates()

        assertEquals(
            listOf(FolderCandidate(LIBRARY_DOCUMENT_URI, LIBRARY_DOCUMENT_NAME, 1234L)),
            candidates,
        )
    }

    @Test
    fun aRevokedFolderListsNoCandidates() = runTest {
        ShadowContentResolver.registerProviderInternal(
            AUTHORITY,
            FakeDocumentsProvider(listOf(LIBRARY_DOCUMENT_ID to LIBRARY_DOCUMENT_NAME)),
        )
        val revoked = writer(FakeStorageFolder(tree = TREE, accessible = false))

        assertEquals(emptyList<FolderCandidate>(), revoked.listCandidates())
        assertEquals(
            emptyList<FolderCandidate>(),
            writer(FakeStorageFolder(tree = null, accessible = true)).listCandidates(),
        )
    }

    @Test
    fun aRevokedFolderListsNothing() = runTest {
        ShadowContentResolver.registerProviderInternal(
            AUTHORITY,
            FakeDocumentsProvider(listOf(LIBRARY_DOCUMENT_ID to LIBRARY_DOCUMENT_NAME)),
        )

        assertEquals(
            emptyList<String>(),
            writer(FakeStorageFolder(tree = TREE, accessible = false)).list(),
        )
        assertEquals(
            emptyList<String>(),
            writer(FakeStorageFolder(tree = null, accessible = true)).list(),
        )
    }

    private fun writer(folder: StorageFolder): AndroidSafeDocumentWriter =
        AndroidSafeDocumentWriter(context.contentResolver, folder)

    /** One tree root of two documents, so a test can see which of them [AndroidSafeDocumentWriter.list] reports. */
    private class FakeDocumentsProvider(
        private val rows: List<Pair<String, String>>,
        private val sizes: Map<String, Long> = emptyMap(),
        private val directoryIds: Set<String> = emptySet(),
    ) : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor = MatrixCursor(projection ?: emptyArray()).apply {
            rows.forEach { (id, name) ->
                addRow(
                    projection?.map { column ->
                        when (column) {
                            DocumentsContract.Document.COLUMN_DOCUMENT_ID -> id
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME -> name
                            DocumentsContract.Document.COLUMN_SIZE -> sizes[id] ?: 0L
                            DocumentsContract.Document.COLUMN_MIME_TYPE ->
                                if (id in directoryIds) {
                                    DocumentsContract.Document.MIME_TYPE_DIR
                                } else {
                                    "application/epub+zip"
                                }
                            else -> null
                        }
                    },
                )
            }
        }

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0
    }

    private fun source(): File =
        File(temporaryFolder.root, "job-1.part").apply { writeBytes(BOOK_BYTES) }

    private class FakeStorageFolder(
        private var tree: String?,
        private var accessible: Boolean,
    ) : StorageFolder {
        override suspend fun treeUri(): String? = tree

        override suspend fun remember(treeUri: String): Boolean {
            tree = treeUri
            accessible = true
            return true
        }

        override suspend fun isAccessible(): Boolean = accessible
    }

    private companion object {
        const val TREE = "content://com.android.externalstorage.documents/tree/primary%3ABooks"
        const val AUTHORITY = "com.android.externalstorage.documents"
        const val DOCUMENT_PREFIX = "content://com.android.externalstorage.documents/document"
        const val LIBRARY_DOCUMENT_NAME = "Frank Herbert - Dune (1965) [8982350c].epub"
        const val LIBRARY_DOCUMENT_ID = "primary:Books/$LIBRARY_DOCUMENT_NAME"
        const val LIBRARY_DOCUMENT_URI =
            "content://com.android.externalstorage.documents/tree/primary%3ABooks/document/" +
                "primary%3ABooks%2FFrank%20Herbert%20-%20Dune%20(1965)%20%5B8982350c%5D.epub"
        const val FOLDER_UNAVAILABLE =
            "The library folder is not available. Choose it again in Settings."
    }
}
