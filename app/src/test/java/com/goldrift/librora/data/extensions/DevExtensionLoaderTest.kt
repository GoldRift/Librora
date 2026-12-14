package com.goldrift.librora.data.extensions

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.model.SourceId
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
class DevExtensionLoaderTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var database: LibroraDatabase
    private lateinit var rootDir: File

    private val probe = ExtensionProbe { _, script -> !script.contains("PROBE_FAIL") }

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LibroraDatabase::class.java,
        ).build()
        rootDir = temp.newFolder("extensions")
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun store(): FileExtensionStore =
        FileExtensionStore(rootDir, database.installedExtensionDao(), probe, clock = { 42L })

    private fun writeDevPackage(
        root: File,
        id: String,
        script: String = "function search() { return []; }",
        withScript: Boolean = true,
    ): File {
        val dir = File(root, id).apply { mkdirs() }
        File(dir, "manifest.json").writeText(
            """
            {
              "id": "$id",
              "name": "Dev Books",
              "version": "1.0.0",
              "apiVersion": 1,
              "mediaTypes": ["ebook"],
              "hosts": ["example.com"],
              "capabilities": ["search"],
              "pagination": "page"
            }
            """.trimIndent(),
        )
        if (withScript) File(dir, "main.js").writeText(script)
        return dir
    }

    @Test
    fun installsDevFolderWithDevOrigin() = runBlocking {
        val devRoot = File(temp.root, "dev").apply { mkdirs() }
        writeDevPackage(devRoot, "com.example.books")

        val installed = DevExtensionLoader(store()).loadFrom(devRoot)

        assertEquals(1, installed)
        val row = database.installedExtensionDao().getById(SourceId("com.example.books"))!!
        assertEquals(ExtensionOrigin.Dev.storageValue, row.origin)
        assertTrue(ExtensionOrigin.parse(row.origin) is ExtensionOrigin.Dev)
    }

    @Test
    fun reloadsEditedScriptAtTheSameVersion() = runBlocking {
        val devRoot = File(temp.root, "dev").apply { mkdirs() }
        val pkg = writeDevPackage(devRoot, "com.example.books", script = "// v1")
        val loader = DevExtensionLoader(store())
        loader.loadFrom(devRoot)

        File(pkg, "main.js").writeText("// v2")
        val installed = loader.loadFrom(devRoot)

        assertEquals(1, installed)
        val stored = store().installed(SourceId("com.example.books"))!!
        assertEquals("// v2", File(stored.directory, "main.js").readText())
    }

    @Test
    fun skipsBrokenSiblingAndKeepsGoing() = runBlocking {
        val devRoot = File(temp.root, "dev").apply { mkdirs() }
        writeDevPackage(devRoot, "com.example.good")
        writeDevPackage(devRoot, "com.example.broken", script = "PROBE_FAIL")

        val installed = DevExtensionLoader(store()).loadFrom(devRoot)

        assertEquals(1, installed)
        assertTrue(store().installed(SourceId("com.example.good")) != null)
        assertNull(store().installed(SourceId("com.example.broken")))
    }

    @Test
    fun missingRootOrIncompleteFolderInstallsNothing() = runBlocking {
        val loader = DevExtensionLoader(store())

        assertEquals(0, loader.loadFrom(File(temp.root, "absent")))

        val devRoot = File(temp.root, "dev").apply { mkdirs() }
        writeDevPackage(devRoot, "com.example.books", withScript = false)
        assertEquals(0, loader.loadFrom(devRoot))
        assertNull(store().installed(SourceId("com.example.books")))
    }
}
