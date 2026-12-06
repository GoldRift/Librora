package com.goldrift.librora.data.download

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.data.settings.LibroraSettings
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AndroidStorageFolderTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var scope: CoroutineScope
    private lateinit var settings: LibroraSettings
    private lateinit var resolver: ContentResolver

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        resolver = context.contentResolver
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        settings = LibroraSettings(
            PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { File(temporaryFolder.root, "settings.preferences_pb") },
            ),
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
        runBlocking { scope.coroutineContext.job.join() }
    }

    @Test
    fun aFolderIsAccessibleOnlyWhileItsGrantIsPersisted() = runTest {
        val folder = AndroidStorageFolder(resolver, settings)
        val tree = "content://com.android.externalstorage.documents/tree/primary%3ABooks"

        assertFalse(folder.isAccessible())

        assertTrue(folder.remember(tree))
        assertEquals(tree, folder.treeUri())
        assertTrue(folder.isAccessible())

        resolver.releasePersistableUriPermission(
            Uri.parse(tree),
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        assertFalse(folder.isAccessible())
    }

    @Test
    fun aRememberedUriWithoutItsGrantStaysInaccessible() = runTest {
        val folder = AndroidStorageFolder(resolver, settings)
        settings.setDownloadFolderUri("content://com.android.externalstorage.documents/tree/primary%3ABooks")

        assertFalse(folder.isAccessible())
    }
}
