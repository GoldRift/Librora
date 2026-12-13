package com.goldrift.librora.data.sources

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.SourceState
import com.goldrift.librora.core.database.SourceStateDao
import com.goldrift.librora.core.model.SourceId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SourceStateRepositoryTest {
    private lateinit var database: LibroraDatabase
    private lateinit var sourceStateDao: SourceStateDao
    private lateinit var repository: SourceStateRepository

    @Before
    fun openDatabase() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LibroraDatabase::class.java,
        ).build()
        sourceStateDao = database.sourceStateDao()
        repository = SourceStateRepository(sourceStateDao)
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun emptyDatabaseReturnsEverySourceEnabledAndUnknown() = runBlocking {
        val all = repository.getAll()
        val observed = repository.observeAll().first()

        val expectedSources = listOf(SourceId.LIBGEN, SourceId.ZLIBRARY, SourceId.ABB)
        assertEquals(expectedSources, all.map { it.sourceId })
        assertEquals(expectedSources, observed.map { it.sourceId })
        assertTrue(all.all { it.enabled })
        assertTrue(all.all { it.health == SourceState.UNKNOWN_HEALTH })
        assertEquals(all, observed)
    }

    @Test
    fun setEnabledPersistsForEveryReadAndKeepsStoredHealth() = runBlocking {
        sourceStateDao.insert(
            SourceState(
                sourceId = SourceId.ZLIBRARY,
                enabled = true,
                health = "DEGRADED",
                lastError = "timeout",
                lastSuccess = 42L,
                parserVersion = "7",
            ),
        )

        repository.setEnabled(SourceId.ZLIBRARY, false)

        val stored = checkNotNull(sourceStateDao.getById(SourceId.ZLIBRARY))
        assertEquals(
            SourceState(
                sourceId = SourceId.ZLIBRARY,
                enabled = false,
                health = "DEGRADED",
                lastError = "timeout",
                lastSuccess = 42L,
                parserVersion = "7",
            ),
            stored,
        )
        val all = repository.getAll()
        assertEquals(false, all.first { it.sourceId == SourceId.ZLIBRARY }.enabled)
        assertEquals("DEGRADED", all.first { it.sourceId == SourceId.ZLIBRARY }.health)
        assertEquals(
            stored,
            repository.observeAll().first().first { it.sourceId == SourceId.ZLIBRARY },
        )
    }

    @Test
    fun setEnabledCreatesADefaultRowForAMissingSource() = runBlocking {
        repository.setEnabled(SourceId.ANNAS, false)

        assertEquals(
            SourceState(
                sourceId = SourceId.ANNAS,
                enabled = false,
                health = SourceState.UNKNOWN_HEALTH,
            ),
            sourceStateDao.getById(SourceId.ANNAS),
        )
        assertEquals(false, repository.getAll().first { it.sourceId == SourceId.ANNAS }.enabled)
    }

    @Test
    fun recordErrorStoresRedactedTextAndPreservesOtherFields() = runBlocking {
        sourceStateDao.insert(
            SourceState(
                sourceId = SourceId.ANNAS,
                enabled = false,
                health = "DEGRADED",
                lastSuccess = 99L,
                parserVersion = "3",
            ),
        )
        val rawMessage =
            "request failed: https://api.example.com/v1/file?token=tbx_SECRET123&name=dune"

        repository.recordError(SourceId.ANNAS, rawMessage)

        val stored = checkNotNull(sourceStateDao.getById(SourceId.ANNAS))
        assertEquals(
            "request failed: https://api.example.com/v1/file?token=[redacted]&name=dune",
            stored.lastError,
        )
        assertFalse(stored.toString().contains("tbx_SECRET123"))
        assertEquals(false, stored.enabled)
        assertEquals("DEGRADED", stored.health)
        assertEquals(99L, stored.lastSuccess)
        assertEquals("3", stored.parserVersion)
    }

    @Test
    fun recordErrorCreatesARedactedDefaultRowForAMissingSource() = runBlocking {
        repository.recordError(SourceId.WELIB, "https://api.example.com/file?api_key=tbx_SECRET456")

        assertEquals(
            SourceState(
                sourceId = SourceId.WELIB,
                lastError = "https://api.example.com/file?api_key=[redacted]",
            ),
            sourceStateDao.getById(SourceId.WELIB),
        )
    }

    @Test
    fun recordSuccessMarksHealthyClearsTheLastErrorAndRecordsParserVersion() = runBlocking {
        sourceStateDao.insert(
            SourceState(
                sourceId = SourceId.LIBGEN,
                enabled = false,
                health = "DEGRADED",
                lastError = "old timeout",
                lastSuccess = 1L,
                parserVersion = "1",
            ),
        )

        repository.recordSuccess(SourceId.LIBGEN, parserVersion = "2", now = 1234L)

        assertEquals(
            SourceState(
                sourceId = SourceId.LIBGEN,
                enabled = false,
                health = "HEALTHY",
                lastError = null,
                lastSuccess = 1234L,
                parserVersion = "2",
            ),
            sourceStateDao.getById(SourceId.LIBGEN),
        )
        assertEquals(
            SourceHealth.HEALTHY,
            repository.getAll().first { it.sourceId == SourceId.LIBGEN }.healthStatus,
        )
    }

    @Test
    fun recordSuccessRedactsSecretsFromTheParserVersion() = runBlocking {
        repository.recordSuccess(
            SourceId.LIBGEN,
            parserVersion = "v3 https://api.example.com/x?token=SECRET7 Bearer SECRET8",
            now = 1234L,
        )

        val stored = checkNotNull(sourceStateDao.getById(SourceId.LIBGEN))
        assertEquals(
            "v3 https://api.example.com/x?token=[redacted] Bearer [redacted]",
            stored.parserVersion,
        )
        assertEquals("HEALTHY", stored.health)
    }

    @Test
    fun recordSuccessCreatesADefaultRowForAMissingSource() = runBlocking {
        repository.recordSuccess(SourceId.WELIB, parserVersion = "9", now = 5L)

        assertEquals(
            SourceState(
                sourceId = SourceId.WELIB,
                health = "HEALTHY",
                lastSuccess = 5L,
                parserVersion = "9",
            ),
            sourceStateDao.getById(SourceId.WELIB),
        )
    }

    @Test
    fun installedIdsFromProviderGetSynthesizedDefaults() = runBlocking {
        val fixture = SourceId("com.example.books")
        val installedBacked = SourceStateRepository(sourceStateDao) { listOf(fixture, SourceId.LIBGEN) }

        val all = installedBacked.getAll()

        assertEquals(listOf(SourceId.LIBGEN, fixture), all.map { it.sourceId })
        assertTrue(all.all { it.enabled })
        assertTrue(all.all { it.health == SourceState.UNKNOWN_HEALTH })
    }

    @Test
    fun setEnabledTrueRefusedWhileRemotelyDisabledButDisableAlwaysWorks() = runBlocking {
        val fixture = SourceId("com.example.books")
        var disabledIds = setOf(fixture)
        val gated = SourceStateRepository(
            sourceStateDao,
            remotelyDisabledIds = { disabledIds },
            installedSourceIds = { listOf(fixture) },
        )

        gated.setEnabled(fixture, false)
        assertEquals(false, gated.getAll().first { it.sourceId == fixture }.enabled)

        gated.setEnabled(fixture, true)
        assertEquals(false, gated.getAll().first { it.sourceId == fixture }.enabled)
        assertEquals(false, checkNotNull(sourceStateDao.getById(fixture)).enabled)

        disabledIds = emptySet()
        gated.setEnabled(fixture, true)
        assertEquals(true, gated.getAll().first { it.sourceId == fixture }.enabled)
    }

    @Test
    fun recordErrorWithoutAHealthKeepsTheKnownHealth() = runBlocking {
        sourceStateDao.insert(
            SourceState(
                sourceId = SourceId.LIBGEN,
                enabled = false,
                health = "DEGRADED",
                lastError = "old timeout",
                lastSuccess = 7L,
                parserVersion = "4",
            ),
        )

        repository.recordError(SourceId.LIBGEN, "still timing out")

        val stored = checkNotNull(sourceStateDao.getById(SourceId.LIBGEN))
        assertEquals("still timing out", stored.lastError)
        assertEquals("DEGRADED", stored.health)
        assertEquals(false, stored.enabled)
        assertEquals(7L, stored.lastSuccess)
        assertEquals("4", stored.parserVersion)
    }

    @Test
    fun recordErrorWithAnExplicitHealthSetsIt() = runBlocking {
        repository.recordError(
            SourceId.ZLIBRARY,
            "challenge page",
            health = SourceHealth.BLOCKED,
        )

        val stored = checkNotNull(sourceStateDao.getById(SourceId.ZLIBRARY))
        assertEquals("BLOCKED", stored.health)
        assertEquals(SourceHealth.BLOCKED, stored.healthStatus)
    }

    @Test
    fun setHealthChangesOnlyHealthAndPreservesEverythingElse() = runBlocking {
        sourceStateDao.insert(
            SourceState(
                sourceId = SourceId.ANNAS,
                enabled = false,
                health = "DEGRADED",
                lastError = "boom",
                lastSuccess = 8L,
                parserVersion = "5",
            ),
        )

        repository.setHealth(SourceId.ANNAS, SourceHealth.BLOCKED)

        assertEquals(
            SourceState(
                sourceId = SourceId.ANNAS,
                enabled = false,
                health = "BLOCKED",
                lastError = "boom",
                lastSuccess = 8L,
                parserVersion = "5",
            ),
            sourceStateDao.getById(SourceId.ANNAS),
        )
    }
}
