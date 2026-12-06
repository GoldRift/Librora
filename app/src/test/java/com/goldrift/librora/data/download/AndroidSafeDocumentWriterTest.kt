package com.goldrift.librora.data.download

import android.app.Application
import android.content.Context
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

    private fun writer(folder: StorageFolder): AndroidSafeDocumentWriter =
        AndroidSafeDocumentWriter(context.contentResolver, folder)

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
        const val DOCUMENT_PREFIX = "content://com.android.externalstorage.documents/document"
        const val FOLDER_UNAVAILABLE =
            "The library folder is not available. Choose it again in Settings."
    }
}
