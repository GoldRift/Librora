package com.goldrift.librora.data.download

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import com.goldrift.librora.core.database.LibroraDatabase
import kotlinx.coroutines.runBlocking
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class DownloadReconcileWorkerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var database: LibroraDatabase
    private lateinit var fake: FakeReconciler

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LibroraDatabase::class.java,
        ).build()
        fake = FakeReconciler(
            database = database,
            files = FileSystemDownloadFiles(temporaryFolder.newFolder("parts")),
            folder = FakeStorageFolder(),
            documents = FakeDocuments(),
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun doWorkCallsReconcileExactlyOnceAndReturnsSuccess() = runBlocking {
        val result = worker().doWork()

        assertEquals(1, fake.calls)
        assertTrue(result is Result.Success)
    }

    @Test
    fun aThrowingReconcileReturnsRetry() = runBlocking {
        fake.failure = RuntimeException("reconcile failed")

        val result = worker().doWork()

        assertEquals(1, fake.calls)
        assertTrue(result is Result.Retry)
    }

    @Test
    fun theWorkerSourceReferencesNoServiceStarterOrTorBoxManager() {
        val source = sourceFile("data/download/DownloadReconcileWorker.kt").readText()

        assertFalse(source.contains("DownloadService"))
        assertFalse(source.contains("DownloadServiceStarter"))
        assertFalse(source.contains("TorBoxJobManager"))
    }

    private fun worker(): DownloadReconcileWorker {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return TestListenableWorkerBuilder.from(context, DownloadReconcileWorker::class.java)
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(
                    appContext: Context,
                    workerClassName: String,
                    workerParameters: WorkerParameters,
                ): ListenableWorker = DownloadReconcileWorker(appContext, workerParameters, fake)
            })
            .build()
    }

    private class FakeReconciler(
        database: LibroraDatabase,
        files: DownloadFiles,
        folder: StorageFolder,
        documents: DocumentProbe,
    ) : DownloadReconciler(database, files, folder, documents) {
        var calls = 0
        var failure: Throwable? = null

        override suspend fun reconcile(): ReconcileReport {
            calls++
            failure?.let { throw it }
            return ReconcileReport(folderAccessible = true)
        }
    }

    private fun sourceFile(relative: String): File {
        val candidates = listOf(
            File("app/src/main/java/com/goldrift/librora/$relative"),
            File("src/main/java/com/goldrift/librora/$relative"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("source not found; tried " + candidates.map { it.absolutePath })
    }
}
